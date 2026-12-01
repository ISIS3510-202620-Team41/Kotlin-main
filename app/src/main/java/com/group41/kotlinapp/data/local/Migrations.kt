package com.group41.kotlinapp.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Migraciones de la base de datos local.
 *
 * ¿Que es una migracion y por que hay que escribirla a mano?
 *
 * Room guarda dentro del archivo de la base de datos un numero de version y una huella de
 * como estan hechas las tablas. Cuando la app arranca, compara esa huella con la del codigo.
 * Si no coinciden, Room no adivina: lanza un error y la app se cierra al abrirse.
 *
 * Eso pasa porque, al agregar una columna nueva en el codigo, el telefono de alguien que ya
 * tenia la app instalada sigue teniendo la tabla vieja, sin esa columna. Room no puede saber
 * por su cuenta si la columna nueva deberia llenarse con ceros, con nulos o con algo calculado.
 *
 * Una migracion es exactamente eso: nosotros le decimos, en SQL, como pasar de la version
 * anterior a la nueva sin perder lo que el usuario ya tenia guardado.
 *
 * La alternativa facil seria `fallbackToDestructiveMigration()`, que le dice a Room
 * "si no cuadra, borra todo y empieza de cero". No se uso a proposito: en esta app la base
 * local es justamente lo que hace que funcione sin internet. Borrarla dejaria al usuario
 * con la pantalla vacia, y peor aun, borraria las inscripciones que todavia no se habian
 * mandado al servidor. Seria perder datos del usuario para ahorrarnos tres lineas.
 */

/**
 * Version 1 -> 2: agrega la columna `pendingSync` a la tabla de actividades.
 *
 * `pendingSync` marca las inscripciones hechas sin internet que el backend aun no conoce.
 */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Tres detalles de esta linea, que son los que la hacen segura:
        //
        // - ALTER TABLE ADD COLUMN agrega la columna a la tabla que ya existe, sin tocar
        //   las filas guardadas. Nadie pierde sus actividades descargadas.
        //
        // - INTEGER y no BOOLEAN: SQLite no tiene tipo booleano. Room guarda los true/false
        //   como 1 y 0. Si escribieramos BOOLEAN aqui, la huella no coincidiria con la que
        //   Room espera y la app fallaria igual, que es justo lo que queriamos evitar.
        //
        // - DEFAULT 0 es obligatorio porque la columna es NOT NULL: las filas que ya estaban
        //   necesitan un valor. 0 significa false, o sea "no esta pendiente", que es lo
        //   correcto: todo lo que se habia guardado antes vino del servidor, asi que ya
        //   estaba sincronizado.
        db.execSQL("ALTER TABLE activities ADD COLUMN pendingSync INTEGER NOT NULL DEFAULT 0")
    }
}

/** Adds the enrollment table and backfills pending joins without changing existing rows. */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS user_enrollments (
                userId TEXT NOT NULL,
                activityId TEXT NOT NULL,
                joined INTEGER NOT NULL,
                cancellationPending INTEGER NOT NULL,
                confirmedJoined INTEGER NOT NULL,
                PRIMARY KEY (userId, activityId)
            )
            """.trimIndent()
        )
        // Sprint 3 stored pending joins under JOIN_ACTIVITY:userId:activityId.
        // The queue ID identifies the account. Cached activities did not store an account ID,
        // so existing confirmed memberships are recovered on the next server refresh.
        db.execSQL(
            """
            INSERT OR IGNORE INTO user_enrollments
                (userId, activityId, joined, cancellationPending, confirmedJoined)
            SELECT userId, substr(id, length('JOIN_ACTIVITY:' || userId || ':') + 1), 1, 0, 0
            FROM pending_actions
            WHERE actionType = 'JOIN_ACTIVITY'
              AND substr(id, 1, length('JOIN_ACTIVITY:' || userId || ':')) =
                  'JOIN_ACTIVITY:' || userId || ':'
              AND length(id) > length('JOIN_ACTIVITY:' || userId || ':')
            """.trimIndent()
        )
    }
}
/** Adds enrollment history timestamps. Version 3 did not record when changes took place. */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE user_enrollments ADD COLUMN enrolledAt INTEGER")
        db.execSQL("ALTER TABLE user_enrollments ADD COLUMN canceledAt INTEGER")
    }
}

/**
 * Version 4 -> 5: agrega las tablas `search_history` y `sync_log`.
 *
 * Nota de numeracion: esta migracion se escribio primero como 2 -> 3, pero al integrarla con
 * la rama principal resulto que ese salto ya estaba ocupado por la tabla de inscripciones
 * (`user_enrollments`), y el 3 -> 4 por sus marcas de tiempo. Dos migraciones distintas no
 * pueden compartir numero: Room las aplica por version, asi que una habria tapado a la otra
 * y la base habria quedado sin una de las dos tablas. Renumerar es la correccion, y no
 * cambia nada de lo que hace.
 *
 * A diferencia de la migracion 1 -> 2, aqui no se toca ninguna tabla existente: solo se
 * crean dos nuevas. Eso la hace mas simple, pero no la hace innecesaria. Room compara la
 * forma completa de la base con la que espera el codigo, y una tabla que falta cuenta
 * igual que una columna que falta: la app no abriria.
 *
 * Por que el SQL esta escrito a mano y palabra por palabra:
 *
 * Room no ejecuta estas sentencias a ciegas. Despues de migrar, vuelve a leer el esquema
 * real del archivo y lo compara con el que deduce de las clases con @Entity. Si algo no
 * coincide (un tipo, un NOT NULL, el nombre de un indice) lanza un error en ese momento.
 * Por eso cada detalle de aqui esta copiado de lo que Room genera:
 *
 * - INTEGER PRIMARY KEY AUTOINCREMENT es lo que corresponde a @PrimaryKey(autoGenerate = true)
 *   sobre un Long. AUTOINCREMENT hace que SQLite nunca reutilice un id borrado, que es lo
 *   que se quiere en un historial: dos filas distintas no deben poder compartir id ni
 *   despues de una limpieza.
 *
 * - REAL para los Double y TEXT para los String, porque esos son los tipos que SQLite
 *   tiene de verdad. SQLite no tiene DOUBLE ni VARCHAR.
 *
 * - `httpCode` es la unica columna sin NOT NULL, porque en el codigo es `Int?`. Representa
 *   algo real: que no hubo respuesta del servidor.
 *
 * - `wasOffline` es INTEGER y no BOOLEAN por la misma razon que `pendingSync` en la
 *   migracion 1 -> 2: SQLite no tiene booleanos y Room guarda 1 y 0.
 *
 * - Los indices llevan el nombre `index_<tabla>_<columnas>`, que es el que Room les pone
 *   por defecto. Con otro nombre, el esquema no coincidiria aunque el indice funcionara.
 */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {

        // Historial de busquedas por cercania.
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `search_history` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `userId` TEXT NOT NULL,
                `latitude` REAL NOT NULL,
                `longitude` REAL NOT NULL,
                `radiusKm` REAL NOT NULL,
                `resultCount` INTEGER NOT NULL,
                `wasOffline` INTEGER NOT NULL,
                `searchedAt` INTEGER NOT NULL
            )
            """.trimIndent()
        )

        // El indice es compuesto y en este orden porque las consultas filtran por usuario
        // y luego ordenan por fecha. Al reves no serviria: SQLite solo puede usar un
        // indice compuesto si la consulta empieza por su primera columna.
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_search_history_userId_searchedAt` " +
                "ON `search_history` (`userId`, `searchedAt`)"
        )

        // Registro de intentos de sincronizacion.
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `sync_log` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `actionId` TEXT NOT NULL,
                `userId` TEXT NOT NULL,
                `actionType` TEXT NOT NULL,
                `outcome` TEXT NOT NULL,
                `httpCode` INTEGER,
                `attemptedAt` INTEGER NOT NULL
            )
            """.trimIndent()
        )

        // Dos indices separados, y no uno compuesto, porque son dos consultas que no
        // comparten el primer campo: una busca el historial de una accion concreta y la
        // otra lista los intentos recientes por fecha.
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_sync_log_actionId` ON `sync_log` (`actionId`)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_sync_log_attemptedAt` ON `sync_log` (`attemptedAt`)"
        )
    }
}

/**
 * Version 5 -> 6: agrega la tabla `deals`, el catalogo de cupones comerciales.
 *
 * Es la persistencia offline del issue #44, y tiene un motivo concreto que no es solo
 * "que se vea sin internet": un cupon se usa de pie en la caja de un local, con el
 * telefono en la mano y a menudo sin senal dentro del edificio. Es justo el momento en
 * que la red falla y justo el momento en que el dato tiene que estar.
 *
 * Detalles del SQL, por lo de siempre: Room vuelve a leer el esquema real despues de
 * migrar y lo compara con el que deduce de las clases con @Entity, asi que cada tipo y
 * cada NOT NULL tienen que coincidir exactamente.
 *
 * - `id` es TEXT y clave primaria, no autogenerado: el cupon nace en el backend y el
 *   telefono guarda una copia. Con un id autogenerado, cada descarga crearia filas nuevas
 *   en lugar de actualizar las que ya estan.
 *
 * - `redeemed` y `pendingSync` son INTEGER porque SQLite no tiene booleanos, igual que
 *   `pendingSync` en `activities`. Llevan DEFAULT 0, que es lo correcto para un cupon
 *   recien descargado: ni redimido, ni pendiente de nada.
 *
 * - `minutesNeeded` es NOT NULL aunque sea una estimacion. Es el campo que cruza con el
 *   tiempo libre del estudiante para la BQ-11, y un nulo ahi dejaria ese cupon fuera de
 *   la comparacion sin que nadie lo note.
 */
val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `deals` (
                `id` TEXT NOT NULL,
                `merchant` TEXT NOT NULL,
                `title` TEXT NOT NULL,
                `description` TEXT,
                `discountPercent` INTEGER NOT NULL,
                `category` TEXT NOT NULL,
                `minutesNeeded` INTEGER NOT NULL,
                `validUntil` TEXT,
                `redemptionCode` TEXT,
                `imageUrl` TEXT,
                `redeemed` INTEGER NOT NULL DEFAULT 0,
                `pendingSync` INTEGER NOT NULL DEFAULT 0,
                `cachedAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent()
        )

        // Dos indices separados porque son dos filtros independientes: el usuario filtra
        // por categoria desde la pantalla, y toda consulta esconde los vencidos. Uno
        // compuesto solo serviria si siempre se filtrara por las dos a la vez.
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_deals_category` ON `deals` (`category`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_deals_validUntil` ON `deals` (`validUntil`)")
    }
}

/**
 * Version 6 -> 7: agrega la tabla `profile_free_slots` para persistir las ventanas libres
 * diarias mostradas en ProfileActivity sin internet.
 */
val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `profile_free_slots` (
                `userId` TEXT NOT NULL,
                `date` TEXT NOT NULL,
                `slotIndex` INTEGER NOT NULL,
                `startIso` TEXT NOT NULL,
                `endIso` TEXT NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`userId`, `date`, `slotIndex`)
            )
            """.trimIndent()
        )
    }
}

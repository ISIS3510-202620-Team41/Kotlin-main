package com.group41.kotlinapp.connectivity

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * El aviso de "estas sin internet" para las pantallas escritas en Compose.
 *
 * Existe como pieza aparte por una razon concreta de la rubrica: no se admite un mensaje
 * por defecto igual en toda la app. Entonces lo que se comparte aqui es el COMPORTAMIENTO
 * (enterarse de que se cayo la red, y el aspecto del aviso), mientras que el texto lo pone
 * cada pantalla, porque lo que el usuario puede seguir haciendo sin conexion es distinto
 * en cada una: en cupones puede redimir, en pendientes solo mirar, en ajustes todo.
 *
 * El equivalente en las pantallas de XML es el TextView `tv_profile_offline_banner` de
 * Perfil, que ya hacia esto mismo antes.
 */

/**
 * Si el telefono tiene internet ahora mismo, y se actualiza solo cuando eso cambia.
 *
 * Se apoya en [ConnectivityObserver], que ya existia: no pregunta cada rato, es Android
 * quien avisa. Lo que agrega esta funcion es traer ese Flow al mundo de Compose, para que
 * perder el wifi vuelva a dibujar la pantalla sin que nadie tenga que refrescar nada.
 *
 * El valor inicial se saca de `currentlyOnline()` y no de `true`. Si se asumiera `true`,
 * una pantalla abierta en modo avion mostraria durante un instante que hay conexion y
 * despues se corregiria sola: el usuario veria el aviso aparecer de la nada.
 *
 * El observador va dentro de `remember` para que no se cree uno nuevo en cada
 * recomposicion; registrar un callback de red por cada redibujado dejaria callbacks
 * colgados gastando bateria.
 */
@Composable
fun rememberIsOnline(): Boolean {
    val context = LocalContext.current
    val observer = remember(context) { ConnectivityObserver(context) }
    val isOnline by observer.isOnline.collectAsState(initial = observer.currentlyOnline())
    return isOnline
}

/**
 * El aviso en si. Ambar y no rojo a proposito: estar sin internet no es un error de la
 * app ni algo que el usuario hizo mal, y pintarlo de rojo lo haria parecer una falla.
 *
 * No bloquea ni tapa nada: es una franja encima del contenido, que sigue funcionando
 * igual debajo. Esa es la diferencia entre avisar y estorbar.
 */
@Composable
fun OfflineNotice(message: String, modifier: Modifier = Modifier) {
    Spacer(modifier = Modifier.height(8.dp))
    Text(
        text = message,
        color = Color(0xFF856404),
        fontSize = 13.sp,
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xFFFFF3CD))
            .padding(12.dp)
    )
}

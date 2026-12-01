package com.group41.kotlinapp

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.group41.kotlinapp.cache.CategoryCardMetadata
import com.group41.kotlinapp.cache.CategoryCardSparseCache
import com.group41.kotlinapp.connectivity.ConnectivityObserver
import com.group41.kotlinapp.storage.OfflineLocalFilesStore
import com.group41.kotlinapp.storage.Sprint3OfflinePreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Activity managing Step 2 of the Activity Creation process (Category Selection).
 *
 * Protected against eventual connectivity: monitors network state reactively, caches
 * category card metadata in a primitive-Int SparseArrayCompat, and persists category drafts
 * concurrently across SharedPreferences and private local files in filesDir.
 */
class CreateActivityStep2Activity : AppCompatActivity() {

    private var selectedCategory: String? = null
    private var selectedCardId: Int? = null
    private val categorySparseCache = CategoryCardSparseCache()
    private val offlinePrefs by lazy { Sprint3OfflinePreferences(this) }
    private val offlineFiles by lazy { OfflineLocalFilesStore(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
        }

        setContentView(R.layout.activity_create_activity_step2)

        val root = findViewById<View>(R.id.main)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        // Restore selections from savedInstanceState first, falling back to Intent extras
        if (savedInstanceState != null) {
            selectedCategory = savedInstanceState.getString(EXTRA_SELECTED_CATEGORY)
            val savedCardId = savedInstanceState.getInt(KEY_SAVED_CARD_ID, -1)
            if (savedCardId != -1) {
                selectedCardId = savedCardId
            }
        } else {
            selectedCategory = intent.getStringExtra(EXTRA_SELECTED_CATEGORY)
            val restoredCardId = intent.getIntExtra(EXTRA_SELECTED_CARD_ID, -1)
            if (restoredCardId != -1) {
                selectedCardId = restoredCardId
            }
        }

        setupCategoryCards()
        setupNavigationButtons()
        observeConnectivity()

        if (selectedCategory == null && selectedCardId == null) {
            restoreDraftFromLocalStorage()
        }
    }

    private fun observeConnectivity() {
        val banner = findViewById<TextView>(R.id.tv_step2_offline_banner)
        val connectivityObserver = ConnectivityObserver(this)
        // repeatOnLifecycle(STARTED) suspende la recolección en background y la reanuda al volver
        // a primer plano, evitando actualizaciones de UI cuando la Activity no es visible.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                connectivityObserver.isOnline.collect { online ->
                    banner.visibility = if (online) View.GONE else View.VISIBLE
                }
            }
        }
    }

    private fun restoreDraftFromLocalStorage() {
        val currentTitle = intent.getStringExtra(CreateActivityStep1Activity.EXTRA_TITLE)?.trim()
        // Corrutina en IO -> múltiples corrutinas anidadas en IO -> retorno explícito a Main.
        lifecycleScope.launch(Dispatchers.IO) {
            val restored = coroutineScope {
                val fileDraftJob = async(Dispatchers.IO) { offlineFiles.readStep2Draft() }
                val prefCategoryJob = async(Dispatchers.IO) {
                    offlinePrefs.getStep2Category() to offlinePrefs.getStep2CardId()
                }
                val fileDraft = fileDraftJob.await()
                val (prefCat, prefCardId) = prefCategoryJob.await()
                // Solo autocompleta si coincide el mismo título en progreso (o si se abrió sin título),
                // preservando intacto el flujo normal cuando alguien empieza una actividad nueva desde Paso 1.
                when {
                    fileDraft != null && !currentTitle.isNullOrBlank() && fileDraft.title == currentTitle ->
                        fileDraft.category to fileDraft.cardId
                    currentTitle.isNullOrBlank() && fileDraft != null ->
                        fileDraft.category to fileDraft.cardId
                    currentTitle.isNullOrBlank() && !prefCat.isNullOrBlank() && prefCardId != -1 ->
                        prefCat to prefCardId
                    else -> null
                }
            }
            if (restored != null) {
                withContext(Dispatchers.Main) {
                    if (selectedCategory == null && selectedCardId == null) {
                        selectedCategory = restored.first
                        selectedCardId = restored.second
                        refreshSelectionVisuals()
                    }
                }
            }
        }
    }

    private fun persistDraftSelection(category: String, cardId: Int) {
        val title = intent.getStringExtra(CreateActivityStep1Activity.EXTRA_TITLE)
        // Guardado concurrente en SharedPreferences y en archivo JSON privado sin tocar el hilo Main.
        lifecycleScope.launch(Dispatchers.IO) {
            coroutineScope {
                val prefsJob = launch(Dispatchers.IO) {
                    offlinePrefs.saveStep2CategorySelection(category, cardId)
                }
                val fileJob = launch(Dispatchers.IO) {
                    offlineFiles.writeStep2Draft(
                        OfflineLocalFilesStore.Step2DraftFile(
                            category = category,
                            cardId = cardId,
                            title = title,
                            savedAtMillis = System.currentTimeMillis()
                        )
                    )
                }
                prefsJob.join()
                fileJob.join()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        selectedCategory?.let { outState.putString(EXTRA_SELECTED_CATEGORY, it) }
        selectedCardId?.let { outState.putInt(KEY_SAVED_CARD_ID, it) }
    }

    private lateinit var cardViews: List<Pair<Int, LinearLayout>>

    private fun setupCategoryCards() {
        // Populate SparseArrayCompat keyed by primitive Int view ID (avoids Integer autoboxing)
        val definitions = listOf(
            CategoryCardMetadata(R.id.card_comida, "ENTRETENIMIENTO", "Comida"),
            CategoryCardMetadata(R.id.card_juego, "ENTRETENIMIENTO", "Juego"),
            CategoryCardMetadata(R.id.card_musica, "ENTRETENIMIENTO", "Música"),
            CategoryCardMetadata(R.id.card_estudio, "ESTUDIO", "Estudio"),
            CategoryCardMetadata(R.id.card_manualidades, "CULTURA", "Manualidades"),
            CategoryCardMetadata(R.id.card_deporte, "DEPORTES", "Deporte"),
            CategoryCardMetadata(R.id.card_cultural, "CULTURA", "Cultural"),
            CategoryCardMetadata(R.id.card_descanso, "ENTRETENIMIENTO", "Descanso")
        )
        definitions.forEach { categorySparseCache.put(it.viewId, it) }

        cardViews = definitions.map { meta ->
            meta.viewId to findViewById<LinearLayout>(meta.viewId)
        }

        // Fallback: if selectedCardId wasn't restored, look up first matching category via SparseArrayCompat
        val currentCategory = selectedCategory
        if (currentCategory != null && selectedCardId == null) {
            selectedCardId = categorySparseCache.findFirstViewIdForCategory(currentCategory)
        }

        if (selectedCategory != null || selectedCardId != null) {
            refreshSelectionVisuals()
        }

        cardViews.forEach { (id, cardLayout) ->
            cardLayout.setOnClickListener {
                val metadata = categorySparseCache.get(id) ?: return@setOnClickListener
                selectedCategory = metadata.canonicalCategory
                selectedCardId = metadata.viewId
                refreshSelectionVisuals()
                persistDraftSelection(metadata.canonicalCategory, metadata.viewId)
            }
        }
    }

    private fun refreshSelectionVisuals() {
        if (!::cardViews.isInitialized) return
        cardViews.forEach { (id, card) ->
            val textView = card.getChildAt(1) as? TextView
            val metadata = categorySparseCache.get(id)
            val isSelected = if (selectedCardId != null) {
                id == selectedCardId
            } else {
                metadata?.canonicalCategory == selectedCategory
            }

            if (isSelected) {
                card.setBackgroundResource(R.drawable.bg_card_selected)
                textView?.setTextColor(ContextCompat.getColor(this, R.color.white))
            } else {
                card.setBackgroundResource(R.drawable.bg_card_white)
                textView?.setTextColor(ContextCompat.getColor(this, R.color.black))
            }
        }
    }

    private fun setupNavigationButtons() {
        val btnBack = findViewById<ImageButton>(R.id.btn_back)
        val btnPrevious = findViewById<MaterialButton>(R.id.btn_previous)
        val btnNext = findViewById<MaterialButton>(R.id.btn_next)

        // Return to Step 1 preserving existing creation data
        val backClickListener = View.OnClickListener { finish() }
        btnBack.setOnClickListener(backClickListener)
        btnPrevious.setOnClickListener(backClickListener)

        btnNext.setOnClickListener {
            if (selectedCategory.isNullOrBlank()) {
                Toast.makeText(this, "Selecciona una categoría", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            // Navigate to Step 3, explicitly referencing incoming activity intent extras
            val intent = Intent(this, CreateActivityStep3Activity::class.java).apply {
                this@CreateActivityStep2Activity.intent.extras?.let { putExtras(it) }
                putExtra(EXTRA_SELECTED_CATEGORY, selectedCategory)
                selectedCardId?.let { putExtra(EXTRA_SELECTED_CARD_ID, it) }
            }
            startActivity(intent)
        }
    }

    companion object {
        const val EXTRA_SELECTED_CATEGORY = "SELECTED_CATEGORY"
        const val EXTRA_SELECTED_CARD_ID = "SELECTED_CARD_ID"
        private const val KEY_SAVED_CARD_ID = "SAVED_CARD_ID"
    }
}
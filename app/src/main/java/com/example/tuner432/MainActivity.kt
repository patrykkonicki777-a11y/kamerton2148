package com.example.tuner432

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ImageView
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import coil.load
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private var controller: MediaController? = null
    private lateinit var controllerFuture: ListenableFuture<MediaController>
    private val io = Executors.newSingleThreadExecutor()

    private lateinit var modeFiles: Button
    private lateinit var modeRadio: Button
    private lateinit var pickButton: Button
    private lateinit var stationSpinner: Spinner
    private lateinit var playButton: Button
    private lateinit var tuningSpinner: Spinner
    private lateinit var status: TextView
    private lateinit var nowPlaying: TextView
    private lateinit var nowStation: TextView
    private lateinit var nowArt: ImageView

    // Lista stacji - start z fallbacku, podmieniana po pobraniu z sieci
    private var stations: List<RadioStation> = RadioStations.fallback

    private var pickedFile: Uri? = null
    private var pickedFileName: String? = null
    private var radioMode = false
    private var currentTuningHz = 432
    private var currentLabel = "\u2014"
    private var currentLogoUrl: String? = null

    private val pickInput = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            pickedFile = uri
            pickedFileName = fileName(uri) ?: "Wybrany plik"
            currentLabel = pickedFileName!!
            nowPlaying.text = currentLabel
            nowStation.visibility = View.GONE
            status.text = "Plik gotowy. Wci\u015Bnij \u25B6"
        }
    }

    private val askNotif = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    private val playerListener = object : Player.Listener {
        override fun onMediaMetadataChanged(md: MediaMetadata) {
            val title = (md.title ?: md.displayTitle)?.toString()?.trim().orEmpty()
            val artist = md.artist?.toString()?.trim().orEmpty()
            val display = when {
                title.isEmpty() -> currentLabel
                artist.isNotEmpty() && !title.contains(artist, ignoreCase = true) -> "$artist \u2013 $title"
                else -> title
            }
            if (display != currentLabel) {
                nowPlaying.text = display         // Wykonawca - Tytuł
                nowStation.text = currentLabel    // pod spodem nazwa stacji
                nowStation.visibility = View.VISIBLE
            } else {
                nowPlaying.text = currentLabel
                nowStation.visibility = View.GONE
            }
            loadArt(md.artworkUri?.toString(), currentLogoUrl)
        }
        override fun onIsPlayingChanged(isPlaying: Boolean) = updateTransport()
        override fun onPlaybackStateChanged(state: Int) = updateTransport()
        override fun onPlayerError(error: PlaybackException) {
            playButton.text = "\u25B6"
            status.text = "Stacja niedost\u0119pna (${error.errorCodeName})"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        modeFiles = findViewById(R.id.modeFiles)
        modeRadio = findViewById(R.id.modeRadio)
        pickButton = findViewById(R.id.pickButton)
        stationSpinner = findViewById(R.id.stationSpinner)
        playButton = findViewById(R.id.playButton)
        tuningSpinner = findViewById(R.id.tuningSpinner)
        status = findViewById(R.id.status)
        nowPlaying = findViewById(R.id.nowPlaying)
        nowStation = findViewById(R.id.nowStation)
        nowArt = findViewById(R.id.nowArt)
        nowArt.clipToOutline = true

        rebuildSpinner()

        stationSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (radioMode && pos in stations.indices) {
                    currentLabel = stations[pos].name
                    currentLogoUrl = stations[pos].logoUrl
                    nowPlaying.text = currentLabel
                    nowStation.visibility = View.GONE
                    loadArt(null, currentLogoUrl)
                }
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        modeFiles.setOnClickListener { setMode(radio = false) }
        modeRadio.setOnClickListener { setMode(radio = true) }
        pickButton.setOnClickListener { pickInput.launch(arrayOf("audio/*")) }
        playButton.setOnClickListener { onPlayClicked() }

        val tuneAdapter = ArrayAdapter(
            this, R.layout.spinner_selected, Tunings.list.map { it.label }
        )
        tuneAdapter.setDropDownViewResource(R.layout.spinner_dropdown)
        tuningSpinner.adapter = tuneAdapter
        tuningSpinner.setSelection(Tunings.indexForHz(currentTuningHz))
        tuningSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                currentTuningHz = Tunings.list[pos].hz
                controller?.playbackParameters =
                    PlaybackParameters(1f, Tunings.pitchFor(currentTuningHz))
                updateTransport()
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            askNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        setMode(radio = false)
        fetchStations()
    }

    /** Pobranie świeżej listy top-PL w tle. ESKA Toruń zawsze zostaje 1. */
    private fun fetchStations() {
        io.execute {
            val fresh = StationProvider.fetchTopPolish(100)
            runOnUiThread {
                if (fresh.isNotEmpty()) {
                    // Przypięta na górze + reszta bez duplikatu ESKA Toruń
                    val rest = fresh.filter { it.name != RadioStations.pinned.name }
                    stations = listOf(RadioStations.pinned) + rest
                    rebuildSpinner()
                    if (radioMode) {
                        currentLabel = stations[0].name
                        nowPlaying.text = currentLabel
                        status.text = "Lista: ${stations.size} stacji \u2713 (ESKA Toru\u0144 na g\u00F3rze)"
                    }
                }
            }
        }
    }

    private fun rebuildSpinner() {
        val adapter = ArrayAdapter(
            this, R.layout.spinner_selected, stations.map { it.name }
        )
        adapter.setDropDownViewResource(R.layout.spinner_dropdown)
        stationSpinner.adapter = adapter
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, token).buildAsync()
        controllerFuture.addListener({
            val c = controllerFuture.get()
            controller = c
            c.addListener(playerListener)
            currentTuningHz = Math.round(c.playbackParameters.pitch * 440f)
            tuningSpinner.setSelection(Tunings.indexForHz(currentTuningHz))
            val t = c.mediaMetadata.title?.toString()?.takeIf { it.isNotBlank() }
            if (t != null) nowPlaying.text = t
            updateTransport()
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onStop() {
        controller?.removeListener(playerListener)
        MediaController.releaseFuture(controllerFuture)
        controller = null
        super.onStop()
    }

    private fun onPlayClicked() {
        val c = controller ?: run { status.text = "\u0141\u0105cz\u0119 z odtwarzaczem\u2026"; return }

        if (c.isPlaying || c.playbackState == Player.STATE_BUFFERING) {
            c.stop()
            playButton.text = "\u25B6"
            status.text = "Zatrzymano."
            return
        }

        val item: MediaItem = if (radioMode) {
            val pos = stationSpinner.selectedItemPosition.coerceIn(0, stations.size - 1)
            val st = stations[pos]
            currentLabel = st.name
            currentLogoUrl = st.logoUrl
            val mdb = MediaMetadata.Builder().setTitle(st.name).setStation(st.name)
            st.nowPlayingId?.let { mdb.setExtras(android.os.Bundle().apply { putInt("npId", it) }) }
            MediaItem.Builder().setUri(st.url).setMediaMetadata(mdb.build()).build()
        } else {
            val uri = pickedFile ?: run { status.text = "Najpierw wybierz plik."; return }
            currentLabel = pickedFileName ?: "Plik"
            MediaItem.Builder().setUri(uri)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(currentLabel).build())
                .build()
        }

        nowPlaying.text = currentLabel
        nowStation.visibility = View.GONE
        c.setMediaItem(item)
        c.prepare()
        c.play()
        playButton.text = "\u25A0"
        status.text = "Buforowanie\u2026"
    }

    private fun updateTransport() {
        val c = controller ?: return
        when {
            c.playbackState == Player.STATE_BUFFERING -> {
                status.text = "Buforowanie\u2026"; playButton.text = "\u25A0"
            }
            c.isPlaying -> {
                status.text = "Gra @ ${currentTuningHz} Hz"
                playButton.text = "\u25A0"
            }
            c.playbackState == Player.STATE_ENDED -> {
                status.text = "Koniec."; playButton.text = "\u25B6"
            }
            else -> playButton.text = "\u25B6"
        }
    }

    private fun setMode(radio: Boolean) {
        radioMode = radio
        if (radio) {
            pickButton.visibility = View.GONE
            stationSpinner.visibility = View.VISIBLE
            modeRadio.setBackgroundResource(R.drawable.pill_active)
            modeRadio.setTextColor(0xFF1A1024.toInt())
            modeFiles.setBackgroundResource(R.drawable.pill_inactive)
            modeFiles.setTextColor(0xFFE7C77B.toInt())
            val pos = stationSpinner.selectedItemPosition.coerceIn(0, stations.size - 1)
            currentLabel = stations[pos].name
            currentLogoUrl = stations[pos].logoUrl
            status.text = "Tryb RADIO. Wybierz stacj\u0119 i \u25B6"
        } else {
            pickButton.visibility = View.VISIBLE
            stationSpinner.visibility = View.GONE
            modeFiles.setBackgroundResource(R.drawable.pill_active)
            modeFiles.setTextColor(0xFF1A1024.toInt())
            modeRadio.setBackgroundResource(R.drawable.pill_inactive)
            modeRadio.setTextColor(0xFFE7C77B.toInt())
            currentLabel = pickedFileName ?: "\u2014"
            currentLogoUrl = null
            status.text = "Tryb PLIKI. Wybierz plik i \u25B6"
        }
        nowPlaying.text = currentLabel
        nowStation.visibility = View.GONE
        loadArt(null, currentLogoUrl)
        controller?.stop()
        playButton.text = "\u25B6"
    }

    /** Pokazuje okładkę utworu, w razie braku logo stacji, a w ostateczności ikonę apki. */
    private fun loadArt(artUri: String?, logoUrl: String?) {
        val source = artUri ?: logoUrl
        if (source != null) {
            nowArt.load(source) {
                placeholder(R.mipmap.ic_launcher)
                error(R.mipmap.ic_launcher)
                crossfade(true)
            }
        } else {
            nowArt.setImageResource(R.mipmap.ic_launcher)
        }
    }

    private fun fileName(uri: Uri): String? {
        var name: String? = null
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) name = c.getString(idx)
        }
        return name
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }
}

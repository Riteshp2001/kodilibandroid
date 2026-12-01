package app.gyrolet.kodilib.sample

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import app.gyrolet.kodilib.EngineState
import app.gyrolet.kodilib.KodiException
import app.gyrolet.kodilib.KodiLib
import app.gyrolet.kodilib.player.MediaItem
import app.gyrolet.kodilib.player.PlaybackStatus
import app.gyrolet.kodilib.player.PlayerState
import app.gyrolet.kodilib.player.ViewMode
import app.gyrolet.kodilib.ui.KodiVideoView
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A small player on KodiLib: Kodi plays in [KodiVideoView], under the app's own controls. */
class MainActivity : Activity() {
    private val scope = MainScope()
    private lateinit var audioFocus: AudioFocus
    private lateinit var videoView: KodiVideoView
    private lateinit var status: TextView
    private lateinit var positionText: TextView
    private lateinit var durationText: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var playPause: Button
    private lateinit var controls: View
    private var userSeeking = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        audioFocus = AudioFocus(this)
        KodiLib.create(applicationContext, SampleApplication.CONFIG)
        setContentView(buildLayout())
        scope.launch { KodiLib.player.state.collect(::render) }
        scope.launch { KodiLib.state.collect { renderStatus() } }
        scope.launch {
            while (true) {
                tick()
                delay(250)
            }
        }
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && intent.getStringExtra(EXTRA_SELF_TEST) == null) KodiLib.player.pause()
    }

    override fun onDestroy() {
        scope.cancel()
        audioFocus.release()
        if (isFinishing) KodiLib.destroy()
        super.onDestroy()
    }

    @Deprecated("Activity API")
    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?,
    ) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        when (requestCode) {
            REQUEST_MEDIA -> open(MediaItem.fromUri(uri))
            REQUEST_SUBTITLE -> report(KodiLib.player.addSubtitle(uri))
        }
    }

    private fun handleIntent(intent: Intent) {
        val selfTest = intent.getStringExtra(EXTRA_SELF_TEST)
        if (selfTest != null) {
            scope.launch { SelfTest(this@MainActivity).run(selfTest) }
            return
        }
        if (intent.action == Intent.ACTION_VIEW) intent.data?.let { open(MediaItem.fromUri(it)) }
    }

    fun open(item: MediaItem) {
        audioFocus.acquire()
        report(KodiLib.player.open(item))
    }

    // ---- UI -----------------------------------------------------------------------------------------

    private fun render(state: PlayerState) {
        playPause.text =
            if (state.status == PlaybackStatus.PLAYING || state.status == PlaybackStatus.BUFFERING) "Pause" else "Play"
        if (state.status == PlaybackStatus.IDLE ||
            state.status == PlaybackStatus.ENDED ||
            state.status == PlaybackStatus.ERROR
        ) {
            audioFocus.release()
        }
        renderStatus()
    }

    private fun renderStatus() {
        val engine = KodiLib.engineState
        val s = KodiLib.player.currentState
        val info = s.mediaInfo
        status.text =
            buildString {
                append(
                    when (engine) {
                        EngineState.Ready -> s.status.name
                        is EngineState.Failed -> "Engine failed: ${engine.message}"
                        else -> "Engine ${engine.javaClass.simpleName}"
                    },
                )
                s.error?.let { append(": ").append(it) }
                s.item?.let { append("\n").append(it.title.ifEmpty { it.label }) }
                if (info != null && info.videoWidth > 0) {
                    append(
                        "\n${info.videoWidth}x${info.videoHeight} ${"%.3f".format(info.frameRate)} fps ${info.hdrType}",
                    )
                    append(
                        "\n${info.videoDecoder}${if (info.isHardwareDecoded) " (hw)" else ""}, " +
                            "${info.audioDecoder} ${info.audioChannels}",
                    )
                }
                if (s.tempo != 1.0) append("\ntempo ${s.tempo}")
            }
    }

    private fun tick() {
        val s = KodiLib.player.currentState
        val position = s.currentPositionMs()
        positionText.text = time(position)
        durationText.text = time(s.durationMs)
        if (!userSeeking) seekBar.progress = if (s.durationMs > 0) (position * SEEK_MAX / s.durationMs).toInt() else 0
    }

    private fun buildLayout(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        videoView = KodiVideoView(this)
        videoView.setOnClickListener {
            controls.visibility =
                if (controls.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        root.addView(
            videoView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )

        status =
            TextView(this).apply {
                setTextColor(Color.WHITE)
                setShadowLayer(4f, 0f, 0f, Color.BLACK)
                setPadding(dp(12), dp(12), dp(12), dp(12))
            }
        root.addView(
            status,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP,
            ),
        )

        val panel =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(0x99000000.toInt())
                setPadding(dp(8), dp(4), dp(8), dp(4))
            }
        controls = panel
        val seekRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        positionText = label()
        durationText = label()
        seekBar =
            SeekBar(this).apply {
                max = SEEK_MAX
                setOnSeekBarChangeListener(
                    object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(
                            bar: SeekBar,
                            progress: Int,
                            fromUser: Boolean,
                        ) = Unit

                        override fun onStartTrackingTouch(bar: SeekBar) {
                            userSeeking = true
                        }

                        override fun onStopTrackingTouch(bar: SeekBar) {
                            userSeeking = false
                            val duration = KodiLib.player.currentState.durationMs
                            if (duration > 0) report(KodiLib.player.seekTo(duration * bar.progress / SEEK_MAX))
                        }
                    },
                )
            }
        seekRow.addView(positionText)
        seekRow.addView(seekBar, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        seekRow.addView(durationText)
        panel.addView(seekRow)

        val buttons = LinearLayout(this)
        buttons.addView(button("Open") { pick(REQUEST_MEDIA, arrayOf("video/*", "audio/*")) })
        buttons.addView(button("URL") { askUrl() })
        buttons.addView(button("-10s") { report(KodiLib.player.seekBy(-10)) })
        playPause = button("Play") { report(KodiLib.player.togglePause()) }
        buttons.addView(playPause)
        buttons.addView(button("+10s") { report(KodiLib.player.seekBy(10)) })
        buttons.addView(button("Speed") { chooseTempo() })
        buttons.addView(button("Audio") { chooseAudio() })
        buttons.addView(button("Subs") { chooseSubtitle() })
        buttons.addView(button("Sub file") { pick(REQUEST_SUBTITLE, arrayOf("*/*")) })
        buttons.addView(button("View") { chooseViewMode() })
        buttons.addView(button("Info") { showInfo() })
        buttons.addView(button("Stop") { report(KodiLib.player.stop()) })
        panel.addView(HorizontalScrollView(this).apply { addView(buttons) })
        root.addView(
            panel,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM,
            ),
        )
        return root
    }

    private fun pick(
        request: Int,
        types: Array<String>,
    ) {
        val intent =
            Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, types)
        @Suppress("DEPRECATION")
        startActivityForResult(intent, request)
    }

    private fun askUrl() {
        val input = EditText(this).apply { inputType = InputType.TYPE_TEXT_VARIATION_URI }
        AlertDialog
            .Builder(this)
            .setTitle("Open URL")
            .setView(input)
            .setPositiveButton("Play") { _, _ ->
                val url = input.text.toString().trim()
                if (url.isNotEmpty()) open(MediaItem.fromUri(Uri.parse(url)))
            }.show()
    }

    private fun chooseTempo() {
        val tempos = doubleArrayOf(0.8, 0.9, 1.0, 1.1, 1.25, 1.5, 1.75, 2.0)
        choose("Speed", tempos.map { "${it}x" }) { report(KodiLib.player.setTempo(tempos[it])) }
    }

    private fun chooseAudio() {
        val streams = KodiLib.player.currentState.audioStreams
        choose("Audio", streams.map { "${it.language} ${it.name} ${it.codec} ${it.channels}ch" }) {
            report(KodiLib.player.selectAudioStream(streams[it].index))
        }
    }

    private fun chooseSubtitle() {
        val subs = KodiLib.player.currentState.subtitles
        choose(
            "Subtitles",
            listOf("Off") + subs.map { "${it.language} ${it.name}${if (it.isForced) " (forced)" else ""}" },
        ) {
            report(
                if (it ==
                    0
                ) {
                    KodiLib.player.setSubtitlesEnabled(false)
                } else {
                    KodiLib.player.selectSubtitle(subs[it - 1].index)
                },
            )
        }
    }

    private fun chooseViewMode() {
        val modes = ViewMode.entries.filter { it != ViewMode.CUSTOM }
        choose("View mode", modes.map { it.name }) { report(KodiLib.player.setViewMode(modes[it])) }
    }

    private fun showInfo() {
        scope.launch {
            val text =
                try {
                    val info = KodiLib.player.mediaInfo().await()
                    val video = KodiLib.player.videoSettings().await()
                    "$info\n\n$video"
                } catch (e: KodiException) {
                    e.message ?: e.toString()
                }
            AlertDialog
                .Builder(this@MainActivity)
                .setTitle("Playback")
                .setMessage(text)
                .setPositiveButton("OK", null)
                .show()
        }
    }

    private fun choose(
        title: String,
        items: List<String>,
        onChoice: (Int) -> Unit,
    ) {
        if (items.isEmpty()) return
        AlertDialog
            .Builder(this)
            .setTitle(title)
            .setItems(items.toTypedArray()) { _, which -> onChoice(which) }
            .show()
    }

    private fun report(call: app.gyrolet.kodilib.KodiCall<*>) {
        call.then(onError = { Toast.makeText(this, it.message, Toast.LENGTH_LONG).show() }) {}
    }

    private fun button(
        text: String,
        onClick: () -> Unit,
    ) = Button(this).apply {
        this.text = text
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun label() =
        TextView(this).apply {
            setTextColor(Color.WHITE)
            setPadding(dp(6), 0, dp(6), 0)
        }

    private fun dp(value: Int) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

    private fun time(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    companion object {
        /** `--es selftest <path>`: runs [SelfTest] on the file and logs its results (tag KodiLibSelfTest). */
        const val EXTRA_SELF_TEST = "selftest"
        private const val REQUEST_MEDIA = 1
        private const val REQUEST_SUBTITLE = 2
        private const val SEEK_MAX = 1000
    }
}

package app.gyrolet.kodilib.input

import app.gyrolet.kodilib.KodiCall
import app.gyrolet.kodilib.internal.EngineClient
import app.gyrolet.kodilib.internal.Json

/**
 * Kodi's input (JSON-RPC `Input.*`): actions, as Kodi's keymaps run them, and text for input
 * dialogs. Actions that act on the player work headless (see [KodiActions]); navigation actions
 * act on Kodi's GUI, which KodiLib does not show.
 */
public class KodiInput internal constructor(
    private val client: EngineClient,
) {
    /** Runs a Kodi action by name, see [KodiActions]. */
    public fun executeAction(action: String): KodiCall<Unit> = call("Input.ExecuteAction", Json.obj("action" to action))

    /** Text for Kodi's open keyboard dialog; [done] closes it. */
    @JvmOverloads
    public fun sendText(
        text: String,
        done: Boolean = true,
    ): KodiCall<Unit> = call("Input.SendText", Json.obj("text" to text, "done" to done))

    /** A button of a keymap ("KB" keyboard, "XG" Xbox gamepad, "R1"/"R2" remotes), held for [holdTimeMs]. */
    @JvmOverloads
    public fun buttonEvent(
        button: String,
        keymap: String = "KB",
        holdTimeMs: Int = 0,
    ): KodiCall<Unit> =
        call(
            "Input.ButtonEvent",
            Json.obj(
                "button" to button,
                "keymap" to keymap,
                "holdtime" to holdTimeMs,
            ),
        )

    private fun call(
        method: String,
        params: Any,
    ): KodiCall<Unit> =
        client.launch {
            client.call(method, params)
        }
}

/**
 * Names of Kodi actions for [KodiInput.executeAction] that act on playback. Kodi has about 200
 * actions (see kodi.wiki "Action IDs"); every name works.
 */
public object KodiActions {
    public const val PLAY: String = "play"
    public const val PAUSE: String = "pause"
    public const val PLAY_PAUSE: String = "playpause"
    public const val STOP: String = "stop"
    public const val SKIP_NEXT: String = "skipnext"
    public const val SKIP_PREVIOUS: String = "skipprevious"
    public const val FAST_FORWARD: String = "fastforward"
    public const val REWIND: String = "rewind"

    /** Tempo one step up or down (0.1). */
    public const val TEMPO_UP: String = "tempoup"
    public const val TEMPO_DOWN: String = "tempodown"

    /** Small step forward (seek step) and back. */
    public const val STEP_FORWARD: String = "stepforward"
    public const val STEP_BACK: String = "stepback"
    public const val BIG_STEP_FORWARD: String = "bigstepforward"
    public const val BIG_STEP_BACK: String = "bigstepback"
    public const val SMALL_STEP_BACK: String = "smallstepback"
    public const val CHAPTER_OR_BIG_STEP_FORWARD: String = "chapterorbigstepforward"
    public const val CHAPTER_OR_BIG_STEP_BACK: String = "chapterorbigstepback"
    public const val NEXT_SCENE: String = "nextscene"
    public const val PREVIOUS_SCENE: String = "previousscene"

    public const val AUDIO_NEXT_LANGUAGE: String = "audionextlanguage"
    public const val AUDIO_DELAY_PLUS: String = "audiodelayplus"
    public const val AUDIO_DELAY_MINUS: String = "audiodelayminus"
    public const val AUDIO_TOGGLE_DIGITAL: String = "audiotoggledigital"
    public const val VOLUME_UP: String = "volumeup"
    public const val VOLUME_DOWN: String = "volumedown"
    public const val MUTE: String = "mute"

    /** Volume amplification one step up or down. */
    public const val VOLUME_AMPLIFICATION_UP: String = "volampup"
    public const val VOLUME_AMPLIFICATION_DOWN: String = "volampdown"

    public const val SHOW_SUBTITLES: String = "showsubtitles"
    public const val NEXT_SUBTITLE: String = "nextsubtitle"
    public const val CYCLE_SUBTITLE: String = "cyclesubtitle"
    public const val SUBTITLE_DELAY_PLUS: String = "subtitledelayplus"
    public const val SUBTITLE_DELAY_MINUS: String = "subtitledelayminus"
    public const val SUBTITLE_SHIFT_UP: String = "subtitleshiftup"
    public const val SUBTITLE_SHIFT_DOWN: String = "subtitleshiftdown"
    public const val SUBTITLE_ALIGN: String = "subtitlealign"

    public const val VIDEO_NEXT_STREAM: String = "videonextstream"

    /** Next view mode (aspect ratio). */
    public const val ASPECT_RATIO: String = "aspectratio"
    public const val ZOOM_IN: String = "zoomin"
    public const val ZOOM_OUT: String = "zoomout"
    public const val ZOOM_NORMAL: String = "zoomnormal"
    public const val VERTICAL_SHIFT_UP: String = "verticalshiftup"
    public const val VERTICAL_SHIFT_DOWN: String = "verticalshiftdown"
    public const val INCREASE_PIXEL_RATIO: String = "increasepar"
    public const val DECREASE_PIXEL_RATIO: String = "decreasepar"
    public const val ROTATE: String = "rotate"
    public const val ROTATE_CCW: String = "rotateccw"

    /** Next HDR to SDR tone mapping method. */
    public const val CYCLE_TONE_MAP_METHOD: String = "cycletonemapmethod"

    /** Switches the display's HDR mode (where the platform can). */
    public const val HDR_TOGGLE: String = "hdrtoggle"
    public const val NEXT_STEREO_MODE: String = "nextstereomode"
    public const val TOGGLE_STEREO_MODE: String = "togglestereomode"

    public const val NEXT_PICTURE: String = "nextpicture"
    public const val PREVIOUS_PICTURE: String = "previouspicture"

    /** Saves a bookmark at the position (Kodi's video database). */
    public const val CREATE_BOOKMARK: String = "createbookmark"

    /** Saves a screenshot (special://screenshots). */
    public const val SCREENSHOT: String = "screenshot"

    public const val CHANNEL_UP: String = "channelup"
    public const val CHANNEL_DOWN: String = "channeldown"
    public const val RECORD: String = "record"
    public const val TOGGLE_COMMERCIAL_SKIP: String = "togglecommskip"
}

package app.gyrolet.kodilib.settings

/**
 * Ids of Kodi settings for playback, for [KodiSettings] and `KodiConfig.Builder.setting()`. Every
 * id of `KodiSettings.settings()` works; these are the ones a player usually needs.
 */
public object KodiSettingIds {
    // ---- Video playback -------------------------------------------------------------------------

    /** Boolean: decode video with MediaCodec (hardware). */
    public const val VIDEO_USE_MEDIACODEC: String = "videoplayer.usemediacodec"

    /**
     * Boolean: MediaCodec renders to the video layer directly (HDR, lowest power); off renders in
     * Kodi's GL layer (Kodi's picture settings, deinterlacing and scaling apply). KodiLib sets it
     * when the application attaches a video surface.
     */
    public const val VIDEO_USE_MEDIACODEC_SURFACE: String = "videoplayer.usemediacodecsurface"

    /**
     * Integer: 0 off, 1 always, 2 on start and stop, 3 on start: Kodi switches the display refresh
     * rate to the video's. With KodiLib the application's window owns the display mode, so Kodi
     * only logs the switch; set the frame rate of the application's Surface instead.
     */
    public const val VIDEO_ADJUST_REFRESH_RATE: String = "videoplayer.adjustrefreshrate"

    /** Boolean: sync playback to the clock (required for tempo, KodiLib keeps it on). */
    public const val VIDEO_SYNC_TO_DISPLAY: String = "videoplayer.usedisplayasclock"

    /** Integer: GL render method (0 auto). */
    public const val VIDEO_RENDER_METHOD: String = "videoplayer.rendermethod"

    /** Integer: 0 to 100 %, the size from which Kodi uses high quality scalers. */
    public const val VIDEO_HQ_SCALERS: String = "videoplayer.hqscalers"

    /** Integer: 0 to 20 %, the aspect ratio error Kodi accepts to fill the screen. */
    public const val VIDEO_ERROR_IN_ASPECT: String = "videoplayer.errorinaspect"

    /** Integer: view mode of 4:3 videos: 0 normal, 1 zoom, 3 wide zoom, 4 stretch 16:9, 7 stretch 16:9 nonlinear. */
    public const val VIDEO_STRETCH_4X3: String = "videoplayer.stretch43"

    /** Boolean: convert Dolby Vision to HDR10 for displays without Dolby Vision. */
    public const val VIDEO_CONVERT_DOLBY_VISION: String = "videoplayer.convertdovi"

    /** List of Integer: HDR formats Kodi passes to the decoder: 0 Dolby Vision, 1 HDR10+. */
    public const val VIDEO_ALLOWED_HDR_FORMATS: String = "videoplayer.allowedhdrformats"

    /** Boolean: prefer the stream flagged default over the preferred language. */
    public const val VIDEO_PREFER_DEFAULT_FLAG: String = "videoplayer.preferdefaultflag"

    /** List of Integer: seek steps in seconds (negative and positive) of Kodi's step seeks. */
    public const val VIDEO_SEEK_STEPS: String = "videoplayer.seeksteps"

    /** Integer: milliseconds Kodi waits to merge step seeks. */
    public const val VIDEO_SEEK_DELAY: String = "videoplayer.seekdelay"

    /** Boolean: teletext. */
    public const val VIDEO_TELETEXT: String = "videoplayer.teletextenabled"

    /** Integer: stereoscopic 3D playback mode. */
    public const val VIDEO_STEREOSCOPIC_MODE: String = "videoplayer.stereoscopicplaybackmode"

    /** Integer: 0 off, else the GUI resolution limit on Android (720, 1080, ...). */
    public const val SCREEN_LIMIT_GUI: String = "videoscreen.limitgui"

    /** Integer: 10-bit GL surfaces: 0 auto detect, 1 never, 2 always. */
    public const val SCREEN_10BIT_SURFACES: String = "videoscreen.10bitsurfaces"

    /** Boolean: the system's SDR peak luminance for the GUI. */
    public const val SCREEN_USE_SYSTEM_SDR_PEAK_LUMINANCE: String = "videoscreen.usesystemsdrpeakluminance"

    /** Integer: peak luminance of the GUI layer (and subtitles) in HDR. */
    public const val SCREEN_GUI_PEAK_LUMINANCE: String = "videoscreen.guipeakluminance"

    /** List of String: display modes Kodi may switch to (refresh rate switching). */
    public const val SCREEN_WHITELIST: String = "videoscreen.whitelist"

    // ---- Audio ------------------------------------------------------------------------------------

    /** Integer: speaker layout Kodi outputs (1 2.0 ... 10 7.1). */
    public const val AUDIO_CHANNELS: String = "audiooutput.channels"

    /** Integer: output configuration: 1 fixed, 2 optimized, 3 best match. */
    public const val AUDIO_CONFIG: String = "audiooutput.config"

    /** Integer: number of volume steps. */
    public const val AUDIO_VOLUME_STEPS: String = "audiooutput.volumesteps"

    /** Boolean: keep the original volume on downmix. */
    public const val AUDIO_MAINTAIN_ORIGINAL_VOLUME: String = "audiooutput.maintainoriginalvolume"

    /** Boolean: upmix stereo to all speakers. */
    public const val AUDIO_STEREO_UPMIX: String = "audiooutput.stereoupmix"

    /** Integer: resample quality: 20 low, 30 medium, 50 high, 100 really high, 101 GPU. */
    public const val AUDIO_PROCESS_QUALITY: String = "audiooutput.processquality"

    /** Integer: percent from which Kodi plays a tempo instead of resampling. */
    public const val AUDIO_ATEMPO_THRESHOLD: String = "audiooutput.atempothreshold"

    /** Integer: sample rate of the output in Hz. */
    public const val AUDIO_SAMPLE_RATE: String = "audiooutput.samplerate"

    /** Integer: how long Kodi keeps the audio output open with silence after playback (see the setting's options). */
    public const val AUDIO_STREAM_SILENCE: String = "audiooutput.streamsilence"

    /** Boolean: bitstream audio to an external decoder (AV receiver). */
    public const val AUDIO_PASSTHROUGH: String = "audiooutput.passthrough"
    public const val AUDIO_AC3_PASSTHROUGH: String = "audiooutput.ac3passthrough"

    /** Boolean: transcode multichannel audio to AC3 for passthrough. */
    public const val AUDIO_AC3_TRANSCODE: String = "audiooutput.ac3transcode"
    public const val AUDIO_EAC3_PASSTHROUGH: String = "audiooutput.eac3passthrough"
    public const val AUDIO_DTS_PASSTHROUGH: String = "audiooutput.dtspassthrough"
    public const val AUDIO_TRUEHD_PASSTHROUGH: String = "audiooutput.truehdpassthrough"
    public const val AUDIO_DTSHD_PASSTHROUGH: String = "audiooutput.dtshdpassthrough"

    /** Boolean: play only the DTS core of DTS-HD when it cannot be passed through. */
    public const val AUDIO_DTSHD_CORE_FALLBACK: String = "audiooutput.dtshdcorefallback"

    /** String: the output device (default AudioTrack). */
    public const val AUDIO_DEVICE: String = "audiooutput.audiodevice"

    /** String: the passthrough output device. */
    public const val AUDIO_PASSTHROUGH_DEVICE: String = "audiooutput.passthroughdevice"

    // ---- Languages ----------------------------------------------------------------------------------

    /** String: preferred audio language ("original", "default", "mediadefault" or a language). */
    public const val PREFERRED_AUDIO_LANGUAGE: String = "locale.audiolanguage"

    /** String: preferred subtitle language ("original", "default", "forced_only", "none" or a language). */
    public const val PREFERRED_SUBTITLE_LANGUAGE: String = "locale.subtitlelanguage"

    /** Boolean: prefer audio streams for the visually impaired. */
    public const val ACCESSIBILITY_AUDIO_VISUAL: String = "accessibility.audiovisual"

    /** Boolean: prefer audio streams for the hearing impaired. */
    public const val ACCESSIBILITY_AUDIO_HEARING: String = "accessibility.audiohearing"

    /** Boolean: prefer subtitles for the hearing impaired. */
    public const val ACCESSIBILITY_SUBTITLES_HEARING: String = "accessibility.subhearing"

    // ---- Subtitles ----------------------------------------------------------------------------------

    /** Integer: 0 manual, 1 bottom of video, 2 bottom of screen, 3 top of video, 4 top of screen. */
    public const val SUBTITLES_ALIGN: String = "subtitles.align"

    /** String: the font ("DEFAULT" or a font file name). */
    public const val SUBTITLES_FONT_NAME: String = "subtitles.fontname"

    /** Integer: font size. */
    public const val SUBTITLES_FONT_SIZE: String = "subtitles.fontsize"

    /** Integer: 0 normal, 1 bold, 2 italics, 3 bold italics. */
    public const val SUBTITLES_STYLE: String = "subtitles.style"

    /** String: text color, ARGB hex ("FFFFFFFF"). */
    public const val SUBTITLES_COLOR: String = "subtitles.colorpick"

    /** Integer: text opacity, 0 to 100. */
    public const val SUBTITLES_OPACITY: String = "subtitles.opacity"

    /** Integer: border size, 0 to 100. */
    public const val SUBTITLES_BORDER_SIZE: String = "subtitles.bordersize"

    /** String: border color, ARGB hex. */
    public const val SUBTITLES_BORDER_COLOR: String = "subtitles.bordercolorpick"

    /** Integer: blur, 0 to 100. */
    public const val SUBTITLES_BLUR: String = "subtitles.blur"

    /** Integer: 0 none, 1 shadow, 2 box, 3 square box. */
    public const val SUBTITLES_BACKGROUND_TYPE: String = "subtitles.backgroundtype"

    /** String: background color, ARGB hex. */
    public const val SUBTITLES_BACKGROUND_COLOR: String = "subtitles.bgcolorpick"

    /** Integer: background opacity, 0 to 100. */
    public const val SUBTITLES_BACKGROUND_OPACITY: String = "subtitles.bgopacity"

    /** String: shadow color, ARGB hex. */
    public const val SUBTITLES_SHADOW_COLOR: String = "subtitles.shadowcolor"

    /** Integer: shadow opacity, 0 to 100. */
    public const val SUBTITLES_SHADOW_OPACITY: String = "subtitles.shadowopacity"

    /** Integer: shadow size, 0 to 100. */
    public const val SUBTITLES_SHADOW_SIZE: String = "subtitles.shadowsize"

    /** Double: vertical margin in percent of the screen height. */
    public const val SUBTITLES_MARGIN_VERTICAL: String = "subtitles.marginvertical"

    /** Boolean: replace the fonts of ASS/SSA subtitles with [SUBTITLES_FONT_NAME]. */
    public const val SUBTITLES_OVERRIDE_FONTS: String = "subtitles.overridefonts"

    /** Integer: override ASS/SSA styles: 0 no, 1 positions, 2 styles, 3 styles and positions. */
    public const val SUBTITLES_OVERRIDE_STYLES: String = "subtitles.overridestyles"

    /** String: the character set of text subtitles ("DEFAULT" or a code page). */
    public const val SUBTITLES_CHARSET: String = "subtitles.charset"

    /** Boolean: show closed captions of the video stream. */
    public const val SUBTITLES_PARSE_CAPTIONS: String = "subtitles.parsecaptions"

    /** List of String: languages to download subtitles in. */
    public const val SUBTITLES_LANGUAGES: String = "subtitles.languages"

    // ---- Network and cache --------------------------------------------------------------------------

    /**
     * Integer: what Kodi buffers: 0 internet filesystems, 1 all filesystems, 2 only true internet
     * filesystems, 3 nothing, 4 all network filesystems (the default).
     */
    public const val CACHE_BUFFER_MODE: String = "filecache.buffermode"

    /** Integer: memory of the read cache in MB (16, 20, ... 1024; see the setting's options). */
    public const val CACHE_MEMORY_SIZE: String = "filecache.memorysize"

    /** Integer: how fast Kodi fills the cache, in percent of the bit rate (400 is 4x; 0 ignores the bit rate). */
    public const val CACHE_READ_FACTOR: String = "filecache.readfactor"

    /** Integer: read chunk size in bytes. */
    public const val CACHE_CHUNK_SIZE: String = "filecache.chunksize"

    /** Boolean: use an HTTP proxy. */
    public const val NETWORK_USE_HTTP_PROXY: String = "network.usehttpproxy"

    /** Integer: 0 HTTP, 1 SOCKS4, 2 SOCKS4A, 3 SOCKS5, 4 SOCKS5 remote DNS, 5 HTTPS. */
    public const val NETWORK_HTTP_PROXY_TYPE: String = "network.httpproxytype"
    public const val NETWORK_HTTP_PROXY_SERVER: String = "network.httpproxyserver"
    public const val NETWORK_HTTP_PROXY_PORT: String = "network.httpproxyport"
    public const val NETWORK_HTTP_PROXY_USERNAME: String = "network.httpproxyusername"
    public const val NETWORK_HTTP_PROXY_PASSWORD: String = "network.httpproxypassword"

    /** Integer: internet bandwidth limit in kbit/s (0 none), for adaptive streams. */
    public const val NETWORK_BANDWIDTH: String = "network.bandwidth"

    // ---- Library ------------------------------------------------------------------------------------

    /** Boolean: extract stream details (codecs, resolution) when files are added. */
    public const val VIDEOS_EXTRACT_FLAGS: String = "myvideos.extractflags"

    /** Boolean: extract thumbnails of chapters. */
    public const val VIDEOS_EXTRACT_CHAPTER_THUMBS: String = "myvideos.extractchapterthumbs"

    /**
     * List of Integer: play the next item automatically for 0 music videos, 1 TV shows, 2 episodes,
     * 3 movies, 4 uncategorized.
     */
    public const val VIDEO_AUTOPLAY_NEXT_ITEM: String = "videoplayer.autoplaynextitem"
}

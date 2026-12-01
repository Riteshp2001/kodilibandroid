package org.xbmc.kodi;

import android.content.Intent;
import android.media.MediaMetadata;
import android.media.session.PlaybackState;

/**
 * Replaces Kodi's MediaSession wrapper of the same name.
 *
 * <p>The host application owns the media session, so Kodi's is never registered with the system;
 * the updates libkodi.so sends here are dropped. The host follows playback through Kodi's
 * notifications instead (see {@link EngineBridge}). The native methods must match libkodi.so's.
 */
public class XBMCMediaSession
{
  native void _onPlayRequested();

  native void _onPauseRequested();

  native void _onNextRequested();

  native void _onPreviousRequested();

  native void _onForwardRequested();

  native void _onRewindRequested();

  native void _onStopRequested();

  native void _onSeekRequested(long pos);

  native boolean _onMediaButtonEvent(Intent intent);

  public XBMCMediaSession()
  {
  }

  // ---- Called by libkodi.so -------------------------------------------------------------------

  public void activate(boolean state)
  {
  }

  private void updatePlaybackState(PlaybackState state)
  {
  }

  private void updateMetadata(MediaMetadata metadata)
  {
  }

  private void updateIntent(Intent intent)
  {
  }
}

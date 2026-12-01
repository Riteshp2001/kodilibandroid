package app.gyrolet.kodilib.sample;

import android.content.Context;
import android.util.Log;

import java.util.Arrays;
import java.util.List;

import app.gyrolet.kodilib.KodiCallback;
import app.gyrolet.kodilib.KodiConfig;
import app.gyrolet.kodilib.KodiException;
import app.gyrolet.kodilib.KodiLib;
import app.gyrolet.kodilib.KodiNotifications;
import app.gyrolet.kodilib.KodiRpcException;
import app.gyrolet.kodilib.player.AudioStream;
import app.gyrolet.kodilib.player.MediaItem;
import app.gyrolet.kodilib.player.PlayerState;
import app.gyrolet.kodilib.settings.KodiSettingIds;
import kotlin.Unit;

/** KodiLib from Java: the same API, with KodiCall.then() or KodiCall.get() instead of await(). */
public final class JavaApiExample
{
  private static final String TAG = "KodiLibJava";

  private JavaApiExample()
  {
  }

  public static void start(Context context, String url)
  {
    KodiConfig config = KodiConfig.builder()
        .setting(KodiSettingIds.AUDIO_PASSTHROUGH, false)
        .debugLogging(false)
        .build();
    KodiLib.create(context, config);

    KodiLib.addNotificationListener(n -> {
      if (KodiNotifications.PLAYER_ON_AV_START.equals(n.getMethod()))
        Log.i(TAG, "started: " + n.getData());
    });
    KodiLib.getPlayer().addStateListener(JavaApiExample::onState);

    MediaItem item = new MediaItem.Builder(url)
        .userAgent("KodiLib sample")
        .startPosition(30_000)
        .build();
    KodiLib.getPlayer().open(item).then(new KodiCallback<Unit>()
    {
      @Override
      public void onResult(Unit result)
      {
        Log.i(TAG, "opening " + url);
      }

      @Override
      public void onError(KodiException error)
      {
        Log.e(TAG, "cannot open " + url, error);
      }
    });
  }

  private static void onState(PlayerState state)
  {
    Log.i(TAG, state.getStatus() + " at " + state.currentPositionMs() + " ms");
    List<AudioStream> streams = state.getAudioStreams();
    if (streams.size() > 1 && state.getCurrentAudioStream() == null)
      KodiLib.getPlayer().selectAudioStream(streams.get(0).getIndex());
  }

  /** Blocking calls are for worker threads. */
  public static String describe()
  {
    try
    {
      String version = KodiLib.getApplication().properties().get(5_000).getVersion().toString();
      Object ping = KodiLib.call("JSONRPC.Ping").get();
      String codec = KodiLib.getInfo().label("VideoPlayer.VideoCodec").get();
      List<String> labels = Arrays.asList("System.BuildVersion", "Player.Process(videofps)");
      return version + " " + ping + " " + codec + " " + KodiLib.getInfo().labels(labels).get();
    }
    catch (KodiRpcException e)
    {
      return "Kodi refused " + e.getMethod() + ": " + e.getCode();
    }
    catch (KodiException e)
    {
      return "no answer: " + e.getMessage();
    }
  }
}

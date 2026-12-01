package org.xbmc.kodi;

import java.nio.charset.StandardCharsets;

/**
 * The engine's access to Kodi: JSON-RPC requests through Kodi's own (package-private) glue, and
 * Kodi's notifications, which libkodi.so delivers here (engine patch 0008).
 */
public final class EngineBridge
{
  /** Receives Kodi's notifications as JSON-RPC notification JSON, on Kodi's announcement thread. */
  public interface NotificationListener
  {
    void onNotification(String json);
  }

  private static XBMCJsonRPC sJsonRpc;
  private static volatile NotificationListener sNotificationListener;

  private EngineBridge()
  {
  }

  /** Runs a JSON-RPC request inside Kodi and returns the JSON response. Any thread. */
  public static String jsonRpc(String request)
  {
    XBMCJsonRPC rpc;
    synchronized (EngineBridge.class)
    {
      if (sJsonRpc == null)
        sJsonRpc = new XBMCJsonRPC();
      rpc = sJsonRpc;
    }
    return rpc._requestJSON(request);
  }

  public static void setNotificationListener(NotificationListener listener)
  {
    sNotificationListener = listener;
  }

  /** Called by libkodi.so with a notification as UTF-8 JSON. */
  @SuppressWarnings("unused")
  public static void onNotification(byte[] json)
  {
    NotificationListener listener = sNotificationListener;
    if (listener != null && json != null)
      listener.onNotification(new String(json, StandardCharsets.UTF_8));
  }
}

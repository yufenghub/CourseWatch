package com.fengyu.coursewatch;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.wifi.WifiManager;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;

public final class NetworkUtils {

    private NetworkUtils() {}

    /**
     * Obtains the primary local IPv4 address of the device on Wi-Fi or local network.
     * Returns null if no active LAN connection is found.
     */
    public static String getLocalIpAddress(Context context) {
        // 1. Try WifiManager if available
        try {
            if (context != null) {
                WifiManager wm = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                if (wm != null && wm.isWifiEnabled()) {
                    int ipInt = wm.getConnectionInfo().getIpAddress();
                    if (ipInt != 0) {
                        return (ipInt & 0xFF) + "." +
                               ((ipInt >> 8) & 0xFF) + "." +
                               ((ipInt >> 16) & 0xFF) + "." +
                               ((ipInt >> 24) & 0xFF);
                    }
                }
            }
        } catch (Exception ignored) {}

        // 2. Enumerate all active network interfaces
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            List<String> fallbacks = new ArrayList<>();

            while (interfaces.hasMoreElements()) {
                NetworkInterface intf = interfaces.nextElement();
                if (!intf.isUp() || intf.isLoopback()) continue;

                String name = intf.getName().toLowerCase();
                boolean isWireless = name.startsWith("wlan") || name.startsWith("wifi") || name.startsWith("ap");

                Enumeration<InetAddress> addrs = intf.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (!addr.isLoopbackAddress() && addr instanceof Inet4Address) {
                        String ip = addr.getHostAddress();
                        if (ip == null || ip.equals("127.0.0.1")) continue;

                        // Prefer wireless interfaces directly
                        if (isWireless) {
                            return ip;
                        }
                        fallbacks.add(ip);
                    }
                }
            }

            // Look for standard private LAN IP in fallbacks (e.g. 192.168.x.x, 10.x.x.x, 172.16-31.x.x)
            for (String ip : fallbacks) {
                if (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172.")) {
                    return ip;
                }
            }

            if (!fallbacks.isEmpty()) {
                return fallbacks.get(0);
            }
        } catch (Exception ignored) {}

        return null;
    }

    public static boolean isNetworkConnected(Context context) {
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                NetworkInfo active = cm.getActiveNetworkInfo();
                return active != null && active.isConnected();
            }
        } catch (Exception ignored) {}
        return false;
    }
}

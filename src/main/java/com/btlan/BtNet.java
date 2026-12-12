package com.btlan;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 只读地查询 Windows 上的“蓝牙网络连接”网卡。
 * 不碰系统设置、不发起配对，避免把游戏进程卷进系统蓝牙状态里。
 */
public final class BtNet {

    private BtNet() {
    }

    public static List<NetworkInterface> all() {
        try {
            return Collections.list(NetworkInterface.getNetworkInterfaces());
        } catch (SocketException e) {
            return List.of();
        }
    }

    public static boolean looksBluetooth(NetworkInterface ni) {
        String display = ni.getDisplayName() == null ? "" : ni.getDisplayName().toLowerCase();
        String name = ni.getName() == null ? "" : ni.getName().toLowerCase();
        return display.contains("bluetooth")
                || display.contains("蓝牙")
                || name.startsWith("bt")
                || name.contains("btnet");
    }

    /** 优先返回已启用的蓝牙网卡；都未启用时返回找到的那块，便于界面提示。 */
    public static NetworkInterface findBluetooth() {
        NetworkInterface fallback = null;
        for (NetworkInterface ni : all()) {
            if (!looksBluetooth(ni)) {
                continue;
            }
            if (fallback == null) {
                fallback = ni;
            }
            try {
                if (ni.isUp()) {
                    return ni;
                }
            } catch (SocketException ignored) {
                // isUp 查询失败按未启用处理
            }
        }
        return fallback;
    }

    public static boolean isUp(NetworkInterface ni) {
        if (ni == null) {
            return false;
        }
        try {
            return ni.isUp();
        } catch (SocketException e) {
            return false;
        }
    }

    public static List<String> addresses(NetworkInterface ni) {
        List<String> out = new ArrayList<>();
        if (ni == null) {
            return out;
        }
        for (InetAddress a : Collections.list(ni.getInetAddresses())) {
            if (a instanceof Inet4Address) {
                out.add("IPv4  " + a.getHostAddress());
            } else if (a instanceof Inet6Address) {
                String host = a.getHostAddress();
                int cut = host.indexOf('%');
                if (cut > 0) {
                    host = host.substring(0, cut);
                }
                out.add("IPv6  " + host);
            }
        }
        return out;
    }

    public static String firstIpv4(NetworkInterface ni) {
        if (ni == null) {
            return null;
        }
        for (InetAddress a : Collections.list(ni.getInetAddresses())) {
            if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                return a.getHostAddress();
            }
        }
        return null;
    }
}

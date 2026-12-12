package com.btlan;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从 Windows 的 ARP 邻居表里找“可能的对方 IP”。
 * 蓝牙 PAN 建好后，只要两边通过一次数据，邻居表里就会留下对方的地址，
 * 这样即使广播/组播都被拦，也能改成点对点发送。
 */
public final class PeerFinder {

    private static final Pattern ARP_LINE = Pattern.compile("^\\s*(\\d{1,3}(?:\\.\\d{1,3}){3})\\s+[0-9a-fA-F]{2}(?:-[0-9a-fA-F]{2}){5}");

    private static volatile List<String> cached = List.of();
    private static volatile long cachedAt;

    private PeerFinder() {
    }

    public static List<String> candidates() {
        long now = System.currentTimeMillis();
        if (now - cachedAt < 5000L) {
            return cached;
        }
        cachedAt = now;

        Set<String> found = new LinkedHashSet<>();
        try {
            Process process = new ProcessBuilder("arp", "-a").redirectErrorStream(true).start();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), Charset.defaultCharset()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    Matcher matcher = ARP_LINE.matcher(line);
                    if (!matcher.find()) {
                        continue;
                    }
                    String ip = matcher.group(1);
                    if (ip.startsWith("224.") || ip.startsWith("239.") || ip.startsWith("255.")
                            || ip.endsWith(".255") || ip.endsWith(".0")) {
                        continue;
                    }
                    found.add(ip);
                }
            }
            process.waitFor();
        } catch (Exception ignored) {
            // 拿不到邻居表就用空列表，广播通道照样工作
        }

        List<String> linkLocal = new ArrayList<>();
        List<String> others = new ArrayList<>();
        for (String ip : found) {
            if (ip.startsWith("169.254.")) {
                linkLocal.add(ip);
            } else {
                others.add(ip);
            }
        }
        linkLocal.addAll(others);
        List<String> result = linkLocal.size() > 32 ? new ArrayList<>(linkLocal.subList(0, 32)) : linkLocal;
        cached = result;
        return result;
    }
}

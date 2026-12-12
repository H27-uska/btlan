package com.btlan;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;

/**
 * 监听 Minecraft 原生的局域网广播（UDP 组播 224.0.2.60:4445）。
 * 只读监听，不影响原版自己的房间发现。
 */
public final class LanDiscovery {

    private static final String GROUP = "224.0.2.60";
    private static final int PORT = 4445;
    private static final int ANNOUNCE_PORT = 4446;
    private static final long EXPIRE_MS = 8000L;

    public static final class Entry {
        public final String motd;
        public final String address;
        public final long lastSeen;

        public Entry(String motd, String address, long lastSeen) {
            this.motd = motd;
            this.address = address;
            this.lastSeen = lastSeen;
        }
    }

    private static final Map<String, Entry> ENTRIES = new ConcurrentHashMap<>();
    private static volatile boolean running;
    private static volatile MulticastSocket socket;
    private static volatile boolean announceListening;
    private static volatile boolean announcerRunning;
    private static volatile DatagramSocket announceSocket;

    private LanDiscovery() {
    }

    /** 额外的“广播开房”通道：不依赖组播，专门应付蓝牙 PAN 不透传组播的情况。 */
    public static synchronized void startAnnouncer() {
        if (!announceListening) {
            announceListening = true;
            Thread t = new Thread(LanDiscovery::announceListenLoop, "btlan-announce-listen");
            t.setDaemon(true);
            t.start();
        }
        if (!announcerRunning) {
            announcerRunning = true;
            Thread t = new Thread(LanDiscovery::announceLoop, "btlan-announcer");
            t.setDaemon(true);
            t.start();
        }
    }

    private static void announceListenLoop() {
        DatagramSocket sock = null;
        try {
            sock = new DatagramSocket(null);
            sock.setReuseAddress(true);
            sock.setBroadcast(true);
            sock.bind(new InetSocketAddress(ANNOUNCE_PORT));
            sock.setSoTimeout(1000);
            announceSocket = sock;
            byte[] buffer = new byte[512];
            while (announceListening) {
                try {
                    DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                    sock.receive(packet);
                    handleAnnounce(packet);
                } catch (SocketTimeoutException ignored) {
                    // 正常超时
                } catch (IOException e) {
                    break;
                }
            }
        } catch (IOException e) {
            // 端口被占用就放弃这条通道，不影响组播通道
        } finally {
            if (sock != null) {
                sock.close();
            }
            announceSocket = null;
        }
    }

    private static void announceLoop() {
        try (DatagramSocket sock = new DatagramSocket()) {
            sock.setBroadcast(true);
            while (announcerRunning) {
                try {
                    Thread.sleep(2000L);
                } catch (InterruptedException e) {
                    break;
                }
                IntegratedServer server = Minecraft.getInstance() == null ? null : Minecraft.getInstance().getSingleplayerServer();
                if (server == null || !server.isPublished()) {
                    continue;
                }
                String payload = "BTLAN|蓝牙房间|" + server.getPort();
                byte[] data = payload.getBytes(StandardCharsets.UTF_8);

                List<InetAddress> targets = broadcastTargets();
                for (String ip : PeerFinder.candidates()) {
                    try {
                        targets.add(InetAddress.getByName(ip));
                    } catch (Exception ignored) {
                        // 单个邻居解析失败不影响其他
                    }
                }
                for (InetAddress target : targets) {
                    try {
                        sock.send(new DatagramPacket(data, data.length, target, ANNOUNCE_PORT));
                    } catch (Exception ignored) {
                        // 单个目标发送失败不影响其他
                    }
                }
            }
        } catch (Exception ignored) {
            // 广播通道不可用
        }
    }

    private static List<InetAddress> broadcastTargets() {
        List<InetAddress> targets = new ArrayList<>();
        try {
            targets.add(InetAddress.getByName("255.255.255.255"));
        } catch (Exception ignored) {
            // 理论上不会失败
        }
        for (NetworkInterface ni : BtNet.all()) {
            try {
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    InetAddress broadcast = ia.getBroadcast();
                    if (broadcast != null) {
                        targets.add(broadcast);
                    }
                }
            } catch (Exception ignored) {
                // 某些网卡拿不到广播地址
            }
        }
        return targets;
    }

    /** 主动问一圈：广播 + 对 ARP 邻居逐个发包，开房的一方会点对点回答案。 */
    public static void probe() {
        DatagramSocket sock = announceSocket;
        if (sock == null) {
            return;
        }
        byte[] data = "BTLAN?|probe".getBytes(StandardCharsets.UTF_8);
        for (InetAddress target : broadcastTargets()) {
            try {
                sock.send(new DatagramPacket(data, data.length, target, ANNOUNCE_PORT));
            } catch (Exception ignored) {
                // 单个目标失败不影响其他
            }
        }
        for (String ip : PeerFinder.candidates()) {
            try {
                sock.send(new DatagramPacket(data, data.length, InetAddress.getByName(ip), ANNOUNCE_PORT));
            } catch (Exception ignored) {
                // 单个邻居失败不影响其他
            }
        }
    }

    private static void replyAnnounce(InetAddress to, int port) {
        DatagramSocket sock = announceSocket;
        IntegratedServer server = Minecraft.getInstance() == null ? null : Minecraft.getInstance().getSingleplayerServer();
        if (sock == null || server == null || !server.isPublished()) {
            return;
        }
        byte[] data = ("BTLAN|蓝牙房间|" + server.getPort()).getBytes(StandardCharsets.UTF_8);
        try {
            sock.send(new DatagramPacket(data, data.length, to, port));
        } catch (Exception ignored) {
            // 回复失败就不回，对方会再问
        }
    }

    private static void handleAnnounce(DatagramPacket packet) {
        try {
            String msg = new String(packet.getData(), packet.getOffset(), packet.getLength(), StandardCharsets.UTF_8).trim();
            if (msg.startsWith("BTLAN?")) {
                replyAnnounce(packet.getAddress(), packet.getPort());
                return;
            }
            if (!msg.startsWith("BTLAN|")) {
                return;
            }
            String[] parts = msg.split("\\|", 3);
            if (parts.length < 3) {
                return;
            }
            String motd = parts[1].isEmpty() ? "未命名房间" : parts[1];
            int port = Integer.parseInt(parts[2].trim());
            String host = packet.getAddress().getHostAddress();
            int scope = host.indexOf('%');
            if (scope > 0) {
                host = host.substring(0, scope);
            }
            String address = host.contains(":") ? "[" + host + "]:" + port : host + ":" + port;
            ENTRIES.put(address, new Entry(motd, address, System.currentTimeMillis()));
        } catch (Exception ignored) {
            // 格式不对就丢掉
        }
    }

    public static synchronized void start() {
        if (running) {
            return;
        }
        running = true;
        Thread thread = new Thread(LanDiscovery::loop, "btlan-lan-discovery");
        thread.setDaemon(true);
        thread.start();
    }

    public static List<Entry> snapshot() {
        long now = System.currentTimeMillis();
        List<Entry> out = new ArrayList<>();
        Iterator<Map.Entry<String, Entry>> it = ENTRIES.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Entry> next = it.next();
            if (now - next.getValue().lastSeen > EXPIRE_MS) {
                it.remove();
            } else {
                out.add(next.getValue());
            }
        }
        out.sort(Comparator.comparing(e -> e.motd));
        return Collections.unmodifiableList(out);
    }

    private static void loop() {
        MulticastSocket sock = null;
        try {
            sock = new MulticastSocket(null);
            sock.setReuseAddress(true);
            sock.bind(new InetSocketAddress(PORT));
            sock.setSoTimeout(1000);
            socket = sock;

            InetAddress group = InetAddress.getByName(GROUP);
            for (NetworkInterface ni : BtNet.all()) {
                try {
                    sock.joinGroup(new InetSocketAddress(group, PORT), ni);
                } catch (Exception ignored) {
                    // 某些虚拟网卡不支持组播，跳过即可
                }
            }

            byte[] buffer = new byte[1024];
            while (running) {
                try {
                    DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                    sock.receive(packet);
                    handle(packet);
                } catch (SocketTimeoutException ignored) {
                    // 正常超时，继续等
                } catch (IOException e) {
                    break;
                }
            }
        } catch (IOException e) {
            // 端口被独占等情况下静默放弃，界面会提示“没发现房间”
        } finally {
            if (sock != null) {
                try {
                    sock.close();
                } catch (Exception ignored) {
                }
            }
            socket = null;
            running = false;
        }
    }

    private static void handle(DatagramPacket packet) {
        try {
            String json = new String(packet.getData(), packet.getOffset(), packet.getLength(), StandardCharsets.UTF_8).trim();
            if (!json.startsWith("{")) {
                return;
            }
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            String motd = obj.has("motd") ? obj.get("motd").getAsString() : "未命名房间";
            int port = obj.has("port") ? obj.get("port").getAsInt() : 25565;

            InetAddress source = packet.getAddress();
            String host = source == null ? null : source.getHostAddress();
            if (host == null) {
                return;
            }
            int scope = host.indexOf('%');
            if (scope > 0) {
                host = host.substring(0, scope);
            }
            String address = host.contains(":") ? "[" + host + "]:" + port : host + ":" + port;
            ENTRIES.put(address, new Entry(motd, address, System.currentTimeMillis()));
        } catch (Exception ignored) {
            // 广播包格式不对就丢掉，不影响其他房间
        }
    }
}

package com.btlan;

import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;
import net.minecraft.Util;

public class BtLanScreen extends Screen {

    private static final int MAX_ROWS = 6;
    private static final int ROW_H = 22;

    private final Screen parent;
    private final List<String> info = new ArrayList<>();
    private List<LanDiscovery.Entry> entries = List.of();
    private String copyTarget;
    private String manualText = "";
    private EditBox manualBox;
    private long lastListCheck;

    public BtLanScreen(Screen parent) {
        super(Component.literal("蓝牙联机面板"));
        this.parent = parent;
        LanDiscovery.start();
        LanDiscovery.startAnnouncer();
    }

    @Override
    protected void init() {
        this.refreshInfo();
        this.entries = LanDiscovery.snapshot();
        this.buildWidgets();
        LanDiscovery.probe();
        this.lastListCheck = System.currentTimeMillis();
    }

    private void buildWidgets() {
        this.clearWidgets();
        this.manualBox = null;

        int cx = this.width / 2;
        int bottom = this.height - 28;
        int manualY = bottom - 26;
        int autoY = bottom - 52;

        // 附近房间列表
        int top = 34 + this.info.size() * 12 + 18;
        int rows = Math.min(MAX_ROWS, Math.max(0, (autoY - 6 - top) / ROW_H));
        for (int i = 0; i < this.entries.size() && i < rows; i++) {
            LanDiscovery.Entry entry = this.entries.get(i);
            String label = entry.motd + "   " + entry.address;
            label = this.font.plainSubstrByWidth(label, 300);
            int y = top + i * ROW_H;
            this.addRenderableWidget(Button.builder(Component.literal(label), b -> this.join(entry.address, entry.motd))
                    .bounds(cx - 160, y, 320, 20).build());
        }

        // 手动输入地址
        this.manualBox = new EditBox(this.font, cx - 160, manualY, 200, 20, Component.literal("对方地址，如 169.254.1.2:25565"));
        this.manualBox.setMaxLength(120);
        this.manualBox.setValue(this.manualText);
        this.addRenderableWidget(this.manualBox);
        this.addRenderableWidget(Button.builder(Component.literal("连接"), b -> {
            String text = this.manualBox == null ? "" : this.manualBox.getValue().trim();
            if (!text.isEmpty()) {
                this.join(text, "附近联机");
            }
        }).bounds(cx + 46, manualY, 90, 20).build());

        // 一键开房 / 自动联机
        this.addRenderableWidget(Button.builder(Component.literal("一键开房"), b -> this.hostLan())
                .bounds(cx - 160, autoY, 156, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("自动联机"), b -> this.autoJoin())
                .bounds(cx + 4, autoY, 156, 20).build());

        // 底部操作
        this.addRenderableWidget(Button.builder(Component.literal("刷新"), b -> {
            this.refreshInfo();
            LanDiscovery.probe();
            this.entries = LanDiscovery.snapshot();
            this.buildWidgets();
        }).bounds(cx - 201, bottom, 96, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("复制地址"), b -> this.copy())
                .bounds(cx - 99, bottom, 96, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("蓝牙设置"), b -> Util.getPlatform().openUri("ms-settings:bluetooth"))
                .bounds(cx + 3, bottom, 96, 20).build());
        this.addRenderableWidget(Button.builder(Component.literal("关闭"), b -> this.onClose())
                .bounds(cx + 105, bottom, 96, 20).build());
    }

    @Override
    public void tick() {
        super.tick();
        long now = System.currentTimeMillis();
        if (now - this.lastListCheck < 2000L) {
            return;
        }
        this.lastListCheck = now;
        List<LanDiscovery.Entry> fresh = LanDiscovery.snapshot();
        if (!sameEntries(fresh, this.entries)) {
            if (this.manualBox != null) {
                this.manualText = this.manualBox.getValue();
            }
            this.entries = fresh;
            this.buildWidgets();
        }
    }

    private static boolean sameEntries(List<LanDiscovery.Entry> a, List<LanDiscovery.Entry> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            if (!a.get(i).address.equals(b.get(i).address) || !a.get(i).motd.equals(b.get(i).motd)) {
                return false;
            }
        }
        return true;
    }

    private void refreshInfo() {
        this.info.clear();
        this.copyTarget = null;

        NetworkInterface bt = BtNet.findBluetooth();
        if (bt == null) {
            this.info.add("没找到蓝牙网卡，请先打开系统蓝牙。");
        } else {
            boolean up = BtNet.isUp(bt);
            this.info.add("蓝牙网卡：" + bt.getDisplayName() + "   [" + (up ? "已连接" : "未连接") + "]");

            List<String> addrs = BtNet.addresses(bt);
            if (addrs.isEmpty()) {
                this.info.add("暂无地址：两台电脑需先配对，并连接“个人区域网”。");
            } else {
                for (String a : addrs) {
                    this.info.add(a);
                }
                if (!up) {
                    this.info.add("（网卡未连接：以上是上次的旧地址）");
                } else {
                    String ipv4 = BtNet.firstIpv4(bt);
                    this.copyTarget = ipv4 != null ? ipv4 : addrs.get(0).replaceFirst("^IPv[46]\\s+", "");
                }
            }
        }

        List<String> peers = PeerFinder.candidates();
        if (!peers.isEmpty()) {
            this.info.add("邻居表候选：" + peers.size() + " 个地址（自动联机会挨个问）");
        }

        IntegratedServer server = this.minecraft.getSingleplayerServer();
        if (server != null && server.isPublished()) {
            String ip = bt == null ? null : BtNet.firstIpv4(bt);
            if (ip == null) {
                this.info.add("已开房：端口 " + server.getPort() + "（蓝牙没连上，暂时没有可复制地址）");
            } else {
                String room = ip + ":" + server.getPort();
                this.info.add("房间地址：" + room);
                this.copyTarget = room;
            }
        }
    }

    private void hostLan() {
        IntegratedServer server = this.minecraft.getSingleplayerServer();
        if (server == null) {
            this.hint("先进一个单人存档世界，再点“一键开房”。");
            return;
        }
        if (!server.isPublished()) {
            boolean ok = server.publishServer(server.getWorldData().getGameType(), false, pickPort());
            if (!ok) {
                this.hint("开房失败：端口被占用，再点一次试试。");
                return;
            }
        }
        this.refreshInfo();
        this.buildWidgets();
        if (this.copyTarget != null) {
            this.minecraft.keyboardHandler.setClipboard(this.copyTarget);
            this.hint("已开房，地址已复制：" + this.copyTarget);
        } else {
            this.hint("已开房，端口 " + server.getPort() + "（先连上蓝牙网络才能复制完整地址）");
        }
    }

    private static int pickPort() {
        for (int port = 25566; port <= 25575; port++) {
            try (ServerSocket probe = new ServerSocket(port)) {
                return port;
            } catch (Exception ignored) {
                // 被占用就试下一个
            }
        }
        return 0;
    }

    private void autoJoin() {
        List<LanDiscovery.Entry> found = LanDiscovery.snapshot();
        if (!found.isEmpty()) {
            LanDiscovery.Entry entry = found.get(0);
            this.join(entry.address, entry.motd);
            return;
        }
        LanDiscovery.probe();
        this.hint("正在问附近的电脑要房间…");
        Thread worker = new Thread(() -> {
            try {
                Thread.sleep(1800L);
            } catch (InterruptedException ignored) {
            }
            Minecraft mc = Minecraft.getInstance();
            if (mc == null) {
                return;
            }
            mc.execute(() -> {
                if (mc.screen != this) {
                    return;
                }
                List<LanDiscovery.Entry> later = LanDiscovery.snapshot();
                if (!later.isEmpty()) {
                    LanDiscovery.Entry entry = later.get(0);
                    this.join(entry.address, entry.motd);
                } else {
                    this.hint("没问到房间：让对方也装新版并点“一键开房”，或手动填地址。");
                }
            });
        }, "btlan-autojoin");
        worker.setDaemon(true);
        worker.start();
    }

    private void join(String address, String name) {
        try {
            String normalized = address.contains(":") ? address : address + ":25565";
            ServerAddress parsed = ServerAddress.parseString(normalized);
            ServerData data = new ServerData(name == null || name.isEmpty() ? normalized : name, normalized, true);
            ConnectScreen.startConnecting(this, this.minecraft, parsed, data, false);
        } catch (Exception e) {
            this.hint("地址无效：" + address);
        }
    }

    private void copy() {
        if (this.copyTarget == null) {
            this.hint("没有可复制的地址：蓝牙还没连接");
            return;
        }
        this.minecraft.keyboardHandler.setClipboard(this.copyTarget);
        this.hint("已复制：" + this.copyTarget);
    }

    private void hint(String text) {
        if (this.minecraft.player != null) {
            this.minecraft.player.displayClientMessage(Component.literal(text), false);
        }
    }

    @Override
    public void onClose() {
        this.minecraft.setScreen(this.parent);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(this.font, this.title, this.width / 2, 16, 0xFFFFFF);

        int y = 34;
        for (String line : this.info) {
            graphics.drawString(this.font, line, this.width / 2 - 201, y, 0xD8DEE9);
            y += 12;
        }

        y += 6;
        graphics.drawString(this.font, "附近的房间（自动发现；没反应就点“自动联机”）", this.width / 2 - 201, y, 0x8FA6C0);
        if (this.entries.isEmpty()) {
            graphics.drawString(this.font, "暂时没发现。让对方点“一键开房”，或手动填对方地址。",
                    this.width / 2 - 160, y + 18, 0x7C8B9E);
        }
    }
}

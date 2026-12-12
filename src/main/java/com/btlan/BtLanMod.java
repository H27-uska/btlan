package com.btlan;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;

@Mod("btlan")
public final class BtLanMod {

    public BtLanMod() {
        MinecraftForge.EVENT_BUS.addListener(BtLanMod::onScreenInit);
        LanDiscovery.start();
        LanDiscovery.startAnnouncer();
    }

    private static void onScreenInit(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof PauseScreen)
                && !(event.getScreen() instanceof JoinMultiplayerScreen)) {
            return;
        }
        event.addListener(Button.builder(Component.literal("蓝牙联机"), button -> {
            event.getScreen().getMinecraft().setScreen(new BtLanScreen(event.getScreen()));
        }).bounds(8, 8, 96, 20).build());
    }
}

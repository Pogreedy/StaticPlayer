package dev.lowcost.staticplayer;

import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerStartingEvent;
import net.minecraftforge.fml.common.event.FMLServerStoppedEvent;

@Mod(modid = Tags.MOD_ID, name = Tags.MOD_NAME, version = Tags.VERSION, acceptableRemoteVersions = "*")
public final class StaticPlayerMod {

    public static final StaticPlayerManager PLAYERS = new StaticPlayerManager();
    public static final SkinService SKINS = new SkinService();
    public static final AutomationManager AUTOMATION = new AutomationManager(PLAYERS);

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        MinecraftForge.EVENT_BUS.register(PLAYERS);
        MinecraftForge.EVENT_BUS.register(AUTOMATION);
        SKINS.initialize(event.getModConfigurationDirectory());
    }

    @Mod.EventHandler
    public void serverStarting(FMLServerStartingEvent event) {
        event.registerServerCommand(new PlayerCommand(PLAYERS, SKINS, AUTOMATION));
    }

    @Mod.EventHandler
    public void serverStopped(FMLServerStoppedEvent event) {
        PLAYERS.clear();
        AUTOMATION.clear();
        SKINS.shutdown();
    }
}

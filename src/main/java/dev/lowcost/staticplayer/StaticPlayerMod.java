package dev.lowcost.staticplayer;

import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerStartingEvent;
import net.minecraftforge.fml.common.event.FMLServerStoppedEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

@Mod(modid = Tags.MOD_ID, name = Tags.MOD_NAME, version = Tags.VERSION, acceptableRemoteVersions = "*")
public final class StaticPlayerMod {

    public static final StaticPlayerManager PLAYERS = new StaticPlayerManager();
    public static final SkinService SKINS = new SkinService();
    public static final AutomationManager AUTOMATION = new AutomationManager(PLAYERS);
    public static final ChunkLoadingManager CHUNK_LOADING = new ChunkLoadingManager(PLAYERS);
    public static final Logger LOGGER = LogManager.getLogger(Tags.MOD_NAME);

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        MinecraftForge.EVENT_BUS.register(PLAYERS);
        MinecraftForge.EVENT_BUS.register(AUTOMATION);
        MinecraftForge.EVENT_BUS.register(CHUNK_LOADING);
        CHUNK_LOADING.initialize(this, new java.io.File(event.getModConfigurationDirectory(), "staticplayer.cfg"));
        SKINS.initialize(event.getModConfigurationDirectory());
    }

    @Mod.EventHandler
    public void serverStarting(FMLServerStartingEvent event) {
        event.registerServerCommand(new PlayerCommand(PLAYERS, SKINS, AUTOMATION, CHUNK_LOADING));
    }

    @Mod.EventHandler
    public void serverStopped(FMLServerStoppedEvent event) {
        CHUNK_LOADING.clear();
        PLAYERS.clear();
        AUTOMATION.clear();
        SKINS.shutdown();
    }
}

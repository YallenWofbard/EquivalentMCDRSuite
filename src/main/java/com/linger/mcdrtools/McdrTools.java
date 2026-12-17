package com.linger.mcdrtools;

import com.linger.mcdrtools.backup.BackupModule;
import com.linger.mcdrtools.config.ModConfig;
import com.linger.mcdrtools.joinmotd.JoinMotdModule;
import com.linger.mcdrtools.menu.AdminMenuModule;
import com.linger.mcdrtools.whereis.WhereIsModule;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * MCDR Tools - a Fabric port of several MCDR plugin features:
 *  - QuickBackupM + TQB  (backup / restore / scheduled backup)
 *  - JoinMOTD            (join welcome message)
 *  - WhereIs             (query / broadcast player coordinates)
 */
public class McdrTools implements ModInitializer {
    public static final String MOD_ID = "mcdrtools";
    public static final Logger LOGGER = LoggerFactory.getLogger("MCDRTools");

    private static ModConfig config;

    @Override
    public void onInitialize() {
        LOGGER.info("[MCDRTools] 初始化中...");
        config = ModConfig.load();

        // Register commands for all modules
        BackupModule.registerCommands();
        JoinMotdModule.register();
        WhereIsModule.registerCommands();
        AdminMenuModule.register();

        // Backup module server lifecycle hooks (scheduled backup, restore-on-restart)
        ServerLifecycleEvents.SERVER_STARTED.register(BackupModule::onServerStarted);
        ServerLifecycleEvents.SERVER_STOPPING.register(BackupModule::onServerStopping);

        LOGGER.info("[MCDRTools] 加载完成。指令: /mcdr(管理菜单), /qb, /tqb, /motd, /whereis, /here");
    }

    public static ModConfig getConfig() {
        return config;
    }
}

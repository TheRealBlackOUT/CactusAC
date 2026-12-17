package dev.cactusac.host;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.GrimExternalAPI;
import ac.grim.grimac.api.GrimAPIProvider;
import ac.grim.grimac.api.GrimAbstractAPI;
import ac.grim.grimac.api.event.EventBus;
import ac.grim.grimac.api.plugin.GrimPlugin;
import ac.grim.grimac.api.plugin.GrimPluginDescription;
import ac.grim.grimac.command.CloudCommandService;
import ac.grim.grimac.internal.platform.bukkit.resolver.BukkitResolverRegistrar;
import ac.grim.grimac.manager.init.Initable;
import ac.grim.grimac.manager.init.start.ExemptOnlinePlayersOnReload;
import ac.grim.grimac.manager.init.start.StartableInitable;
import ac.grim.grimac.platform.api.Platform;
import ac.grim.grimac.platform.api.PlatformLoader;
import ac.grim.grimac.platform.api.PlatformServer;
import ac.grim.grimac.platform.api.command.CommandService;
import ac.grim.grimac.platform.api.manager.ItemResetHandler;
import ac.grim.grimac.platform.api.manager.MessagePlaceHolderManager;
import ac.grim.grimac.platform.api.manager.PlatformPluginManager;
import ac.grim.grimac.platform.api.manager.cloud.CloudPlatformCommandArguments;
import ac.grim.grimac.platform.api.player.PlatformPlayerFactory;
import ac.grim.grimac.platform.api.scheduler.PlatformScheduler;
import ac.grim.grimac.platform.api.sender.Sender;
import ac.grim.grimac.platform.api.sender.SenderFactory;
import ac.grim.grimac.platform.bukkit.BukkitPlatformServer;
import ac.grim.grimac.platform.bukkit.initables.BukkitBStats;
import ac.grim.grimac.platform.bukkit.initables.BukkitLuckPermsInitable;
import ac.grim.grimac.platform.bukkit.initables.BukkitTickEndEvent;
import ac.grim.grimac.platform.bukkit.manager.BukkitCloudPlatformCommandArguments;
import ac.grim.grimac.platform.bukkit.manager.BukkitItemResetHandler;
import ac.grim.grimac.platform.bukkit.manager.BukkitMessagePlaceHolderManager;
import ac.grim.grimac.platform.bukkit.manager.BukkitPermissionRegistrationManager;
import ac.grim.grimac.platform.bukkit.manager.BukkitPlatformPluginManager;
import ac.grim.grimac.platform.bukkit.player.BukkitPlatformPlayerFactory;
import ac.grim.grimac.platform.bukkit.scheduler.bukkit.BukkitPlatformScheduler;
import ac.grim.grimac.platform.bukkit.scheduler.folia.FoliaPlatformScheduler;
import ac.grim.grimac.platform.bukkit.sender.BukkitSenderFactory;
import ac.grim.grimac.platform.bukkit.utils.placeholder.PlaceholderAPIExpansion;
import ac.grim.grimac.utils.anticheat.LogUtil;
import ac.grim.grimac.utils.lazy.LazyHolder;
import com.github.retrooper.packetevents.PacketEventsAPI;
import io.github.retrooper.packetevents.factory.spigot.SpigotPacketEventsBuilder;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.incendo.cloud.CommandManager;
import org.incendo.cloud.brigadier.BrigadierSetting;
import org.incendo.cloud.brigadier.CloudBrigadierManager;
import org.incendo.cloud.bukkit.CloudBukkitCapabilities;
import org.incendo.cloud.execution.ExecutionCoordinator;
import org.incendo.cloud.paper.LegacyPaperCommandManager;

import java.io.File;
import java.util.logging.Logger;

/**
 * Startet die uebernommene Grim-Engine innerhalb von CactusAC. Entspricht GrimACBukkitLoaderPlugin aus Grim
 * (GPL-3.0, siehe NOTICE.md), nur dass nicht eine eigene JavaPlugin-Klasse, sondern das Host-Plugin (CactusAC)
 * verwendet wird. Grims Dateien (Config, Meldungen, Strafen) liegen unter plugins/CactusAC/grim/, damit sie
 * nicht mit der config.yml von CactusAC kollidieren.
 */
public final class EngineLoader implements PlatformLoader {

    private final JavaPlugin host;
    private final LazyHolder<PlatformScheduler> scheduler = LazyHolder.simple(this::createScheduler);
    private final LazyHolder<PacketEventsAPI<?>> packetEvents = LazyHolder.simple(() -> SpigotPacketEventsBuilder.build(this.host()));
    private final LazyHolder<BukkitSenderFactory> senderFactory = LazyHolder.simple(BukkitSenderFactory::new);
    private final LazyHolder<ItemResetHandler> itemResetHandler = LazyHolder.simple(BukkitItemResetHandler::new);
    private final LazyHolder<CommandService> commandService = LazyHolder.simple(this::createCommandService);
    private final CloudPlatformCommandArguments commandArguments = new BukkitCloudPlatformCommandArguments();

    private final PlatformPlayerFactory platformPlayerFactory = new BukkitPlatformPlayerFactory();
    private final PlatformPluginManager pluginManager = new BukkitPlatformPluginManager();
    private final GrimPlugin plugin;
    private final PlatformServer platformServer = new BukkitPlatformServer();
    private final MessagePlaceHolderManager messagePlaceHolderManager = new BukkitMessagePlaceHolderManager();
    private final BukkitPermissionRegistrationManager permissionManager = new BukkitPermissionRegistrationManager();

    public EngineLoader(JavaPlugin host) {
        this.host = host;
        BukkitResolverRegistrar registrar = new BukkitResolverRegistrar();
        registrar.registerAll(GrimAPI.INSTANCE.getExtensionManager());
        GrimPlugin base = registrar.resolvePlugin(host);
        File dataFolder = new File(host.getDataFolder(), "grim");
        this.plugin = new GrimPlugin() {
            @Override
            public GrimPluginDescription getDescription() {
                return base.getDescription();
            }

            @Override
            public Logger getLogger() {
                return base.getLogger();
            }

            @Override
            public File getDataFolder() {
                return dataFolder;
            }
        };
    }

    private JavaPlugin host() {
        return host;
    }

    /** Muss in CactusAC#onLoad aufgerufen werden. */
    public void load() {
        EngineHost.init(host, this);
        GrimAPI.INSTANCE.load(this, getBukkitInitTasks());
    }

    /** CactusAC#onEnable. */
    public void start() {
        GrimAPI.INSTANCE.start();
    }

    /** CactusAC#onDisable. */
    public void stop() {
        GrimAPI.INSTANCE.stop();
    }

    private Initable[] getBukkitInitTasks() {
        return new Initable[]{
                new ExemptOnlinePlayersOnReload(),
                new BukkitTickEndEvent(),
                new BukkitBStats(),
                new BukkitLuckPermsInitable(),
                (StartableInitable) () -> {
                    if (BukkitMessagePlaceHolderManager.hasPlaceholderAPI) {
                        new PlaceholderAPIExpansion().register();
                    }
                }
        };
    }

    @Override
    public PlatformScheduler getScheduler() {
        return scheduler.get();
    }

    @Override
    public PlatformPlayerFactory getPlatformPlayerFactory() {
        return platformPlayerFactory;
    }

    @Override
    public PacketEventsAPI<?> getPacketEvents() {
        return packetEvents.get();
    }

    @Override
    public ItemResetHandler getItemResetHandler() {
        return itemResetHandler.get();
    }

    @Override
    public CommandService getCommandService() {
        return commandService.get();
    }

    @Override
    public SenderFactory<CommandSender> getSenderFactory() {
        return senderFactory.get();
    }

    @Override
    public GrimPlugin getPlugin() {
        return plugin;
    }

    @Override
    public PlatformPluginManager getPluginManager() {
        return pluginManager;
    }

    @Override
    public PlatformServer getPlatformServer() {
        return platformServer;
    }

    @Override
    public MessagePlaceHolderManager getMessagePlaceHolderManager() {
        return messagePlaceHolderManager;
    }

    @Override
    public BukkitPermissionRegistrationManager getPermissionManager() {
        return permissionManager;
    }

    @Override
    @SuppressWarnings("removal")
    public void registerAPIService() {
        final GrimExternalAPI externalAPI = GrimAPI.INSTANCE.getExternalAPI();
        final EventBus eventBus = externalAPI.getEventBus();
        final GrimPlugin grimPlugin = GrimAPI.INSTANCE.getGrimPlugin();

        // Grim-Ereignisse an die alte Bukkit-Event-API weiterreichen (fuer Plugins, die darauf hoeren).
        eventBus.get(ac.grim.grimac.api.event.events.GrimJoinEvent.class).onJoin(grimPlugin, (user) ->
                Bukkit.getPluginManager().callEvent(new ac.grim.grimac.api.events.GrimJoinEvent(user)));

        eventBus.get(ac.grim.grimac.api.event.events.GrimQuitEvent.class).onQuit(grimPlugin, (user) ->
                Bukkit.getPluginManager().callEvent(new ac.grim.grimac.api.events.GrimQuitEvent(user)));

        eventBus.get(ac.grim.grimac.api.event.events.GrimReloadEvent.class).onReload(grimPlugin, (success) ->
                Bukkit.getPluginManager().callEvent(new ac.grim.grimac.api.events.GrimReloadEvent(success)));

        eventBus.subscribe(grimPlugin, ac.grim.grimac.api.event.events.FlagEvent.class, event -> {
            ac.grim.grimac.api.events.FlagEvent bukkitEvent =
                    new ac.grim.grimac.api.events.FlagEvent(event.getUser(), event.getCheck(), event::getVerbose);
            Bukkit.getPluginManager().callEvent(bukkitEvent);
            event.setCancelled(event.isCancelled() || bukkitEvent.isCancelled());
        }, 0, false, EngineLoader.class);

        eventBus.get(ac.grim.grimac.api.event.events.CommandExecuteEvent.class).onCommandExecuteSupplier(grimPlugin,
                (user, check, verbose, command, cancelled) -> {
                    ac.grim.grimac.api.events.CommandExecuteEvent bukkitEvent =
                            new ac.grim.grimac.api.events.CommandExecuteEvent(user, check, verbose, command);
                    Bukkit.getPluginManager().callEvent(bukkitEvent);
                    return cancelled || bukkitEvent.isCancelled();
                });

        eventBus.get(ac.grim.grimac.api.event.events.CompletePredictionEvent.class).onCompletePrediction(grimPlugin,
                (user, check, offset, cancelled) -> {
                    ac.grim.grimac.api.events.CompletePredictionEvent bukkitEvent =
                            new ac.grim.grimac.api.events.CompletePredictionEvent(user, check, "", offset);
                    Bukkit.getPluginManager().callEvent(bukkitEvent);
                    return cancelled || bukkitEvent.isCancelled();
                });

        GrimAPIProvider.init(externalAPI);
        Bukkit.getServicesManager().register(GrimAbstractAPI.class, externalAPI, host, ServicePriority.Normal);
    }

    private PlatformScheduler createScheduler() {
        return GrimAPI.INSTANCE.getPlatform() == Platform.FOLIA ? new FoliaPlatformScheduler() : new BukkitPlatformScheduler();
    }

    private CommandService createCommandService() {
        try {
            return new CloudCommandService(this::createCloudCommandManager, commandArguments);
        } catch (Throwable t) {
            LogUtil.warn("CRITICAL: Failed to initialize Command Framework. "
                    + "Grim will continue to run with no commands.", t);
            return () -> { };
        }
    }

    private CommandManager<Sender> createCloudCommandManager() {
        LegacyPaperCommandManager<Sender> manager = new LegacyPaperCommandManager<>(
                host,
                ExecutionCoordinator.simpleCoordinator(),
                senderFactory.get()
        );
        if (manager.hasCapability(CloudBukkitCapabilities.NATIVE_BRIGADIER)) {
            try {
                manager.registerBrigadier();
                CloudBrigadierManager<Sender, ?> cbm = manager.brigadierManager();
                cbm.settings().set(BrigadierSetting.FORCE_EXECUTABLE, true);
            } catch (Throwable t) {
                LogUtil.error("Failed to register Brigadier native completions. Falling back to standard completions.", t);
            }
        } else if (manager.hasCapability(CloudBukkitCapabilities.ASYNCHRONOUS_COMPLETION)) {
            manager.registerAsynchronousCompletions();
        }
        return manager;
    }

    public BukkitSenderFactory getBukkitSenderFactory() {
        return senderFactory.get();
    }
}


package chatty;

import chatty.ChannelFavorites.Favorite;
import chatty.ChannelStateManager.ChannelStateListener;
import chatty.Chatty.PathType;
import chatty.Commands.CommandParsedArgs;
import chatty.WhisperManager.WhisperListener;
import chatty.gui.GuiUtil;
import chatty.gui.Highlighter;
import chatty.gui.MainGui;
import chatty.gui.colors.UsercolorManager;
import chatty.gui.components.SelectReplyMessage;
import chatty.gui.components.SelectReplyMessage.SelectReplyMessageResult;
import chatty.gui.components.admin.StatusHistory;
import chatty.gui.components.eventlog.EventLog;
import chatty.gui.components.menus.UserContextMenu;
import chatty.gui.components.textpane.ModLogInfo;
import chatty.gui.components.updating.Stuff;
import chatty.gui.components.updating.Version;
import chatty.gui.defaults.DefaultsDialog;
import chatty.gui.laf.LaF;
import chatty.gui.laf.LaF.LaFSettings;
import chatty.lang.Language;
import chatty.splash.Splash;
import chatty.util.*;
import chatty.util.TimerCommand.TimerResult;
import chatty.util.api.*;
import chatty.util.api.ResultManager.CreateClipResult;
import chatty.util.api.StreamInfo.StreamType;
import chatty.util.api.StreamInfo.ViewerStats;
import chatty.util.api.StreamLiveTracker.Transition;
import chatty.util.api.TwitchApi.RequestResultCode;
import chatty.util.api.eventsub.EventSubListener;
import chatty.util.api.eventsub.EventSubManager;
import chatty.util.api.eventsub.payloads.*;
import chatty.util.api.pointsfeed.AdStart;
import chatty.util.api.pointsfeed.PointsFeed;
import chatty.util.api.pointsfeed.RewardRedemption;
import chatty.util.api.usericons.Usericon;
import chatty.util.api.usericons.UsericonManager;
import chatty.util.chatlog.ChatLog;
import chatty.util.commands.CustomCommand;
import chatty.util.commands.CustomCommands;
import chatty.util.commands.Parameters;
import chatty.util.ffz.FrankerFaceZ;
import chatty.util.ffz.FrankerFaceZListener;
import chatty.gui.components.textpane.UserNotice;
import chatty.util.history.HistoryManager;
import chatty.util.history.HistoryMessage;
import chatty.util.history.OutageBackfillManager;
import chatty.util.history.OutageMessage;
import chatty.util.history.QueuedMessage;
import chatty.util.irc.MsgTags;
import chatty.util.irc.UsernoticeInfo;
import chatty.util.irc.UserTagsUtil;
import chatty.util.settings.FileManager;
import chatty.util.settings.Settings;
import chatty.util.settings.SettingsListener;
import chatty.util.seventv.SevenTV;
import chatty.util.seventv.WebPUtil;
import chatty.util.srl.SpeedrunsLive;
import chatty.util.tts.TextToSpeech;
import chatty.util.tts.TextToSpeechCommands;

import javax.swing.*;
import java.awt.*;
import java.io.File;
import java.lang.management.ManagementFactory;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.SecureRandom;
import java.util.*;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.logging.FileHandler;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The main client class, responsible for managing most parts of the program.
 * 
 * @author tduva
 */
public class TwitchClient {
    
    private static final Logger LOGGER = Logger.getLogger(TwitchClient.class.getName());
    
    private volatile boolean shuttingDown = false;
    private volatile boolean settingsAlreadySavedOnExit = false;
    
    /**
     * The URL to get a token. Needs to end with the scopes so other ones can be
     * added.
     */
    public static final String REQUEST_TOKEN_URL = "https://id.twitch.tv/oauth2/authorize"
            + "?response_type=token"
            + "&client_id="+Chatty.CLIENT_ID
            + "&redirect_uri="+Chatty.REDIRECT_URI
            + "&force_verify=true"
            + "&scope=";

    /**
     * Holds the Settings object, which is used to store and retrieve renametings
     */
    public final Settings settings;
    
    public final ChatLog chatLog;
    
    private final TwitchConnection c;
    
    /**
     * Holds the TwitchApi object, which is used to make API requests
     */
    public final TwitchApi api;
    
    public final EventSubManager eventSub;
    private final PointsFeed pointsFeed;
    
    public final EmotesetManager emotesetManager;
    
    public final BTTVEmotes bttvEmotes;
    
    public final FrankerFaceZ frankerFaceZ;
    
    public final SevenTV sevenTV;
    
    public final ChannelFavorites channelFavorites;
    
    public final UsercolorManager usercolorManager;
    
    public final UsericonManager usericonManager;
    
    public final Addressbook addressbook;
    
    public final SpeedrunsLive speedrunsLive;
    
    public final Speedruncom speedruncom;
    
    public final StatusHistory statusHistory;
    
    public final StreamStatusWriter streamStatusWriter;
    private final StreamLiveTracker streamLiveTracker = new StreamLiveTracker();
    
    protected final BotNameManager botNameManager;
    
    protected final CustomNames customNames;
    
    private final AutoModCommandHelper autoModCommandHelper;
    
    public final RoomManager roomManager;

    public final HistoryManager historyManager;

    public final OutageBackfillManager outageBackfillManager;

    /**
     * Per-channel downtime generation (see
     * {@link TwitchConnection#getDowntimeGeneration()}) outage backfill has
     * already run for, so a channel isn't re-backfilled for the same
     * outage on every subsequent part/rejoin within the same connection.
     */
    private final Map<String, Long> outageBackfillGenerationByChannel = new ConcurrentHashMap<>();

    private final SendMessageManager sendMessageManager;
    
    /**
     * Holds the UserManager instance, which manages all the user objects.
     */
    //protected UserManager users = new UserManager();
    
    /**
     * A reference to the Main Gui.
     */
    protected final MainGui g;
    
    private final List<String> cachedDebugMessages = new ArrayList<>();
    private final List<String> cachedWarningMessages = new ArrayList<>();
    
    /**
     * User used for testing without connecting.
     */
    private User testUser;
    private final StreamInfo testStreamInfo = new StreamInfo("testStreamInfo", null);
    
    private Webserver webserver;
    private String webserverState;
    private final SettingsManager settingsManager;
    private final SpamProtection spamProtection;
    public final CustomCommands customCommands;
    public final Commands commands = new Commands();
    private final TimerCommand timerCommand;
    
    private final StreamHighlightHelper streamHighlights;
    
    private final Set<String> refreshRequests = Collections.synchronizedSet(new HashSet<>());
    
    private final WhisperManager w;
    private final IrcLogger ircLogger;
    
    private boolean fixServer = false;
    private String launchCommand;
    
    public TwitchClient(Map<String, String> args) {
        // Logging
        new Logging(this);
        Thread.setDefaultUncaughtExceptionHandler(new ErrorHandler());
        
        LOGGER.info("### Log start ("+DateTime.fullDateTime()+")");
        LOGGER.info(Chatty.chattyVersion());
        LOGGER.info(Helper.systemInfo());
        LOGGER.info("[Working Directory] "+System.getProperty("user.dir")
                +" [Settings Directory] "+Chatty.getPath(PathType.SETTINGS)
                +" [Classpath] "+System.getProperty("java.class.path")
                +" [Launch Options] "+ManagementFactory.getRuntimeMXBean().getInputArguments());
        
        Helper.checkSLF4JBinding();
        
        // Settings
        settingsManager = new SettingsManager();
        settings = settingsManager.settings;
        settingsManager.defineSettings();
        settingsManager.loadSettingsFromFile();
        settingsManager.loadCommandLineSettings(args);
        settingsManager.overrideSettings();
        settingsManager.debugSettings();
        settingsManager.backupFiles();
        settingsManager.startAutoSave(this);
        
        MacAwtOptions.setMacLookSettings(settings);
        GuiUtil.inputLimitsEnabled = settings.getBoolean("inputLimitsEnabled");
        
        Chatty.setSettings(settings);
        
        Language.setLanguage(settings.getString("language"));
        /**
         * Not sure how much there is that doesn't get affected by a locale
         * change at this point, but it's pretty much as early as it can be when
         * loaded from the settings.
         */
        Helper.setDefaultLocale(settings.getString("locale"));
        Helper.setDefaultTimezone(settings.getString("timezone"));
        
        String pathDebug = Chatty.getPathDebug();
        if (!StringUtil.isNullOrEmpty(pathDebug)) {
            LOGGER.info(pathDebug);
        }
        
        launchCommand = args.get("cc");
        
        addressbook = new Addressbook(Chatty.getPath(PathType.SETTINGS).resolve("addressbook").toString(),
            Chatty.getPath(PathType.SETTINGS).resolve("addressbookImport.txt").toString(), settings);
        if (!addressbook.loadFromSettings()) {
            addressbook.loadFromFile();
        }
        addressbook.setSomewhatUniqueCategories(settings.getString("abUniqueCats"));
        if (settings.getBoolean("abAutoImport")) {
            addressbook.enableAutoImport();
        }
        
        initDxSettings();
        /**
         * Set a proper user agent. The default Java user agent may be rejected
         * by some servers.
         */
        System.setProperty("http.agent", "Chatty "+Chatty.VERSION);
        System.setProperty("jna.debug_load", "true");
        
        // After graphic settings (what is changed here shouldn't affect stuff before this
        if (!settingsManager.wasMainFileLoaded()) {
            DefaultsDialog.showAndWait(settings);
        }
        
        IconManager.setCustomIcons(settings.getList("icons"));
        if (settings.getBoolean("splash")) {
            Splash.initSplashScreen(Splash.getLocation((String)settings.mapGet("windows", "main")));
        }

        // Create after Logging is created, since that resets some stuff
        ircLogger = new IrcLogger();

        createTestUser("tduva", "");
        
        api = new TwitchApi(new TwitchApiResults(), new MyStreamInfoListener());
        addTwitchApiResultListeners();
        bttvEmotes = new BTTVEmotes(new EmoteListener(), api);
        TwitchEmotesApi.api.setTwitchApi(api);
        Timestamp.setTwitchApi(api);
        
        eventSub = new EventSubManager("wss://eventsub.wss.twitch.tv/ws", new EventSubResults(), api);
//        eventSub = new EventSubManager("ws://localhost:8080/eventsub", new EventSubResults(), api);
        pointsFeed = new PointsFeed(
                (stream, result) -> api.waitForUserId(r -> result.accept(r.getId(stream)), stream),
                new PointsFeedResults(),
                getEnabledPointsFeedTopics());
        settings.addSettingChangeListener((setting, type, value) -> {
            if (Set.of("pointsFeed", "adStartMessage", "activityFeed").contains(setting)) {
                Set<PointsFeed.Topic> enabled = getEnabledPointsFeedTopics();
                for (PointsFeed.Topic topic : PointsFeed.Topic.values()) {
                    pointsFeed.setEnabled(topic, enabled.contains(topic));
                }
            }
        });
        
        frankerFaceZ = new FrankerFaceZ(new EmoticonsListener(), settings, api);
        sevenTV = new SevenTV(new EmoteListener(), api);
        
        ImageCache.setDefaultPath(Chatty.getPathCreate(PathType.CACHE).resolve("img"));
        ImageCache.setCachingEnabled(settings.getBoolean("imageCache"));
        ImageCache.deleteExpiredFiles();
        EmoticonSizeCache.loadFromFile();

        usercolorManager = new UsercolorManager(settings);
        usericonManager = new UsericonManager(settings);
        // Runs under the UsericonManager lock, so it must stay a cache read;
        // the setting is checked first so no lookup is queued while the feature is off.
        usericonManager.setLiveCheck(user -> settings.getBoolean("liveChatterIcons")
                && !user.isBroadcaster()
                && api.isChatterLive(user.getId()));
        customCommands = new CustomCommands(settings, api, this);
        botNameManager = new BotNameManager(settings);
        settings.addSettingsListener(new SettingSaveListener());

        streamHighlights = new StreamHighlightHelper(settings, api);
        
        customNames = new CustomNames(settings);
        
        chatLog = new ChatLog(settings);
        chatLog.start();
        
        testUser.setUserSettings(new User.UserSettings(100, usercolorManager, addressbook, usericonManager));
        
        speedrunsLive = new SpeedrunsLive();
        speedruncom = new Speedruncom(api);
        
        statusHistory = new StatusHistory(settings);
        settings.addSettingsListener(statusHistory);
        
        spamProtection = new SpamProtection();
        spamProtection.setLinesPerSeconds(settings.getString("spamProtection"));
        
        roomManager = new RoomManager(new MyRoomUpdatedListener());
        channelFavorites = new ChannelFavorites(settings, roomManager);

        historyManager = new HistoryManager(settings);
        outageBackfillManager = new OutageBackfillManager(settings);
        
        c = new TwitchConnection(new Messages(), settings, "main", roomManager);
        c.setUserSettings(new User.UserSettings(
                settings.getInt("userDialogMessageLimit"),
                usercolorManager, addressbook, usericonManager));
        c.setCustomNamesManager(customNames);
        c.setBotNameManager(botNameManager);
        c.addChannelStateListener(new ChannelStateUpdater());
        c.setMaxReconnectionAttempts(settings.getLong("maxReconnectionAttempts"));
        
        // Uses TwitchConnection
        AccessChecker.setInstance(new AccessChecker(settings, this));
        
        w = new WhisperManager(new MyWhisperListener(), settings, c, this);
        
        streamStatusWriter = new StreamStatusWriter(Chatty.getPath(PathType.EXPORT), api);
        streamStatusWriter.setSetting(settings.getString("statusWriter"));
        streamStatusWriter.setEnabled(settings.getBoolean("enableStatusWriter"));
        settings.addSettingChangeListener(streamStatusWriter);
        
        LaF.setLookAndFeel(LaFSettings.fromSettings(settings));
        GuiUtil.addMacKeyboardActions();
        
        if (settings.getBoolean("webp")) {
            WebPUtil.runIfWebPAvailable(() -> {});
        }
        WebPUtil.setUseWebP(settings.getBoolean("webp"));
        
        // Create GUI
        LOGGER.info("Create GUI..");
        g = new MainGui(this);
        c.setJoinPrioritySupplier(g::getJoinPrioritySnapshot);
        g.loadSettings();
        emotesetManager = new EmotesetManager(api, g, settings);
        
        autoModCommandHelper = new AutoModCommandHelper(g, api);
        sendMessageManager = new SendMessageManager(api::sendChatMessage, g);
        
        timerCommand = new TimerCommand(settings, new TimerCommand.TimerAction() {
            @Override
            public void performAction(String command, String chan, Parameters parameters, Set<TimerCommand.Option> options) {
                if (isChannelOpen(chan)) {
                    textInput(c.getRoomByChannel(chan), command, parameters);
                }
                else if (options.contains(TimerCommand.Option.CHANNEL_LENIENT)) {
                    parameters.put(TimerCommand.TIMER_PARAMETERS_KEY_CHANGED_CHANNEL, "true");
                    textInput(g.getActiveRoom(), command, parameters);
                }
                else {
                    g.printSystem("Timed command not run, channel " + chan + " not open or not valid");
                    g.printTimerLog("Timed command not run, channel " + chan + " not open or not valid: " + command);
                }
            }

            @Override
            public void log(String line) {
                g.printTimerLog(line);
            }
        });
        
        // showGui() queues client.init() on the EDT, which uses the fields above
        g.showGui();
        
        if (Chatty.DEBUG) {
            Room testRoom =  Room.createRegular("");
            g.addUser(new User("josh", testRoom));
            g.addUser(new User("joshua", testRoom));
            User j = new User("joshimuz", "Joshimuz", testRoom);
            for (int i=0;i<99;i++) {
                j.addMessage("abc", false, null);
            }
            j.addMessage("abc", false, "abc-id");
            j.addMessage("blah", true, "blah-id");
            j.setDisplayNick("Joshimoose");
            j.setTurbo(true);
            j.setVip(true);
            g.addUser(j);
            g.addUser(new User("jolzi", testRoom));
            g.addUser(new User("john", testRoom));
            User t = new User("tduva", testRoom);
            for (int i=0;i<100;i++) {
                t.addMessage("abc", false, null);
            }
            t.setModerator(true);
            g.addUser(t);
            User kb = new User("kabukibot", "Kabukibot", testRoom);
            for (int i=0;i<80;i++) {
                kb.addMessage("abc", false, null);
            }
            kb.clearLinesIfInactive(0);
            kb.addMessage("abc", false, null);
            kb.setDisplayNick("reallyLongDisplayNickAndStuffBlahNeedsToBeLonger");
            kb.setBot(true);
            g.addUser(kb);
            User l = new User("lotsofs", "LotsOfS", testRoom);
            for (int i=0;i<120;i++) {
                l.addMessage("abc", false, null);
            }
            l.clearLinesIfInactive(0);
            for (int i=0;i<100;i++) {
                l.addMessage("abc", false, null);
            }
            l.addMessage("abc", false, null);
            l.setSubscriber(true);
            g.addUser(l);
            User a = new User("anders", testRoom);
            for (int i=0;i<120;i++) {
                a.addMessage("abc", false, null);
            }
            a.setSubscriber(true);
            a.setVip(true);
            g.addUser(a);
            g.addUser(new User("apex1", testRoom));
            g.addUser(new User("xfwefawf32q4543t5greger", testRoom));
            User af = new User("applefan", testRoom);
            for (int i=0;i<101;i++) {
                af.addMessage("abc", false, null);
            }
//            Map<String, String> badges = new LinkedHashMap<>();
//            badges.put("bits", "100");
//            af.setTwitchBadges(badges);
//            g.addUser("", af);
//            g.addUser("", new User("austrian_", ""));
//            g.addUser("", new User("adam_ak", ""));
//            g.addUser("", new User("astroman", ""));
//            g.addUser("", new User("xxxandre369xxx", ""));
//            g.addUser("", new User("all_that_stuff_", ""));
//            g.addUser("", new User("adam_ak_stole_my_bike", ""));
//            g.addUser("", new User("bikelover", ""));
//            g.addUser("", new User("bicyclefan", ""));
//            g.addUser("", new User("botnak", "Botnak", ""));
//            g.addUser("", new User("brett", ""));
//            g.addUser("", new User("bll", ""));
//            g.addUser("", new User("bzp______________", ""));
//            g.addUser("", new User("7_dm", ""));
            
            String[] chans = new String[]{"europeanspeedsterassembly","esamarathon2","heinki","joshimuz","lotsofs","test","a","b","c"};
            for (String chan : chans) {
                //g.printLine(chan, "test");
            }
        }
    }
    
    public void init() {
        LOGGER.info("GUI shown");
        Splash.closeSplashScreen();
        
        // Output any cached warning messages
        warning(null);
        
        if (!settingsManager.checkSettingsDir()) {
            warning("The settings directory could not be created, so Chatty"
                    + " will not function correctly. Make sure that "+Chatty.getPath(PathType.SETTINGS)
                    + " is accessible or change it using launch options.");
            return;
        }
        
        addCommands();
        g.addGuiCommands();
        updateCustomCommands();
        
        // Request some stuff
        // Don't request for now, since new API is a bit weird with :) emotes
//        api.getEmotesBySets("0");
        
        // Before checkNewVersion(), so "updateAvailable" is already updated
        checkForVersionChange();
        // Check version, if enabled in this build
        if (Chatty.VERSION_CHECK_ENABLED) {
            checkNewVersion();
        }
        
        Helper.parseChannelHelper = new Helper.ParseChannelHelper() {
            @Override
            public Collection<String> getFavorites() {
                return channelFavorites.getFavorites();
            }

            @Override
            public Collection<String> getNamesByCategory(String category) {
                return addressbook.getNamesByCategory(category);
            }

            @Override
            public boolean isStreamLive(String stream) {
                StreamInfo info = api.getCachedStreamInfo(stream);
                return info != null && info.isValidEnough() && info.getOnline();
            }
        };
        
        // Connect or open connect dialog
        if (settings.getBoolean("connectOnStartup")) {
            prepareConnection();
        } else {
            switch ((int)settings.getLong("onStart")) {
                case 1:
                    g.openConnectDialog(null);
                    break;
                case 2:
                    prepareConnectionWithChannel(settings.getString("autojoinChannel"));
                    break;
                case 3:
                    prepareConnectionWithChannel(settings.getString("previousChannel"));
                    break;
                case 4:
                    prepareConnectionWithChannel(Helper.buildStreamsString(channelFavorites.getFavorites()));
                    break;
            }
            
        }
        
        // Shutdown hook
        Runtime.getRuntime().addShutdownHook(new Thread(new Shutdown(this)));
        
        if (Chatty.DEBUG) {
            //textInput(Room.EMPTY, "/test3");
        }
        
        UserContextMenu.client = this;
        
        customCommandLaunch(launchCommand);
        launchCommand = null;
        
        String timerCommandLoadResult = timerCommand.loadFromSettings(settings);
        if (timerCommandLoadResult != null) {
            g.printSystem(timerCommandLoadResult);
        }
        
        String customPathsWarning = Chatty.getInvalidPathInfo();
        if (!customPathsWarning.isEmpty()) {
            SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(g, customPathsWarning));
        }
    }
    

    /**
     * Based on the current renametings, rename the system properties to disable
     * Direct3D and/or DirectDraw.
     */
    private void initDxSettings() {
        try {
            Boolean d3d = !settings.getBoolean("nod3d");
            Boolean ddraw = settings.getBoolean("noddraw");
            String uiScale = null;
            if (settings.getLong("uiScale") > 0) {
                uiScale = String.valueOf(settings.getLong("uiScale") / 100.0);
            }
            LOGGER.info(String.format("d3d: %s (%s) / noddraw: %s (%s) / opengl: (%s) / retina: %s / uiScale: %s",
                    d3d, System.getProperty("sun.java2d.d3d"),
                    ddraw, System.getProperty("sun.java2d.noddraw"),
                    System.getProperty("sun.java2d.opengl"),
                    GuiUtil.hasRetinaDisplay(),
                    uiScale));
            System.setProperty("sun.java2d.d3d", d3d.toString());
            System.setProperty("sun.java2d.noddraw", ddraw.toString());
            if (uiScale != null) {
                System.setProperty("sun.java2d.uiScale", uiScale);
            }
        } catch (SecurityException ex) {
            LOGGER.warning("Error setting drawing settings: "+ex.getLocalizedMessage());
        }
    }
    
    public void updateCustomCommands() {
        customCommands.update(commands);
    }
    
    /**
     * Check if the current version (Chatty.VERSION) is different from the
     * "currentVersion" in the settings, which means a different version is
     * being run compared to the last time.
     * 
     * If a new version is detected, updates the "currentVersion" setting,
     * clears the "updateAvailable" setting and opens the release info.
     */
    private void checkForVersionChange() {
        String currentVersion = settings.getString("currentVersion");
        if (!currentVersion.equals(Chatty.VERSION)) {
            settings.setString("currentVersion", Chatty.VERSION);
            // Changed version, so should check for update properly again
            settings.setString("updateAvailable", "");
            if (settingsManager.wasMainFileLoaded()) {
                // Don't bother user if settings were corrupted or new install
                g.openReleaseInfo();
            }
        }
    }
    
    /**
     * Checks for a new version if the last check was long enough ago.
     */
    private void checkNewVersion() {
        Version.check(settings, (newVersion,releases) -> {
            if (newVersion != null) {
                g.setUpdateAvailable(newVersion, releases);
            } else {
                g.printSystem("You already have the newest version.");
            }
        });
    }
    
    /**
     * Creates the test user, also allowing it to be recreated with another name
     * or channel for testing while the programm is running.
     * 
     * @param name
     * @param channel 
     */
    private void createTestUser(String name, String channel) {
        testUser = new User(name, name, Room.createRegular(channel));
        testUser.setColor(new Color(94, 0, 211));
        // Force color correction for longer userinfo color label
        testUser.setColor(new Color(255, 255, 255));
        //testUser.setColor(new Color(0,216,107));
        //testUser.setBot(true);
        //testUser.setTurbo(true);
        testUser.setModerator(true);
        testUser.setSubscriber(true);
        //testUser.setAdmin(true);
        //testUser.setStaff(true);
        //testUser.setBroadcaster(true);
//        LinkedHashMap<String, String> badgesTest = new LinkedHashMap<>();
//        badgesTest.put("global_mod", "1");
//        badgesTest.put("moderator", "1");
//        badgesTest.put("premium", "1");
//        badgesTest.put("bits", "1000000");
//        testUser.setTwitchBadges(badgesTest);
    }
    
    /**
     * Close all channels except the ones in the given Array.
     * 
     * @param except 
     */
    private void closeAllChannelsExcept(String[] except) {
        Set<String> copy = c.getChannelsToRejoin();
        for (String channel : copy) {
            if (!Arrays.asList(except).contains(channel)) {
                closeChannel(channel);
            }
        }
    }
    
    /**
     * Close a channel by either parting it if it is currently joined or
     * just closing the tab.
     * 
     * @param channel 
     */
    public void closeChannel(String channel) {
        if (c.onChannel(channel)) {
            c.partChannel(channel);
        }
        else { // Always remove channel (or try to), so it can be closed even if it bugged out
            Room room = roomManager.getRoom(channel);
            logViewerstats(channel);
            c.closeChannel(channel);
            closeChannelStuff(room);
            g.removeChannel(channel);
            chatLog.closeChannel(room.getFilename());
            updateStreamInfoChannelOpen(channel);
        }
        historyManager.channelClosed(Helper.toStream(channel));
    }
    
    private void closeChannelStuff(Room room) {
        // Check if not on any associated channel anymore
        if (!c.onOwnerChannel(room.getOwnerChannel())) {
            frankerFaceZ.left(room.getOwnerChannel());
            eventSub.unlistenRaid(room.getStream());
            eventSub.unlistenPoll(room.getStream());
            eventSub.unlistenShield(room.getStream());
            eventSub.unlistenShoutouts(room.getStream());
            eventSub.unlistenModActions(room.getStream());
            eventSub.unlistenAutoMod(room.getStream());
            eventSub.unlistenSuspicousMessage(room.getStream());
            eventSub.unlistenWarnings(room.getStream());
            eventSub.unlistenMessageHeld(room.getStream());
            pointsFeed.unlisten(room.getStream());
            streamLiveTracker.forget(room.getStream());
        }
    }
    
    private void addressbookCommands(String channel, User user, String text) {
        if (settings.getString("abCommandsChannel").equalsIgnoreCase(channel)
                && user.isModerator()) {
            text = text.trim();
            if (text.length() < 2) {
                return;
            }
            String command = text.split(" ")[0].substring(1);
            List<String> activatedCommands =
                    Arrays.asList(settings.getString("abCommands").split(","));
            if (activatedCommands.contains(command)) {
                String commandText = text.substring(1);
                g.printSystem("[Ab/Mod] "+addressbook.command(commandText));
            }
        }
    }

    public String getUsername() {
        return c.getUsername();
    }
    
    public User getUser(String channel, String name) {
        return c.getUser(channel, name);
    }
    
    public User getExistingUser(String channel, String name) {
        return c.getExistingUser(channel, name);
    }
    
    public User getLocalUser(String channel) {
        return c.getExistingUser(channel, c.getUsername());
    }
    
    public void clearUserList() {
        c.setAllOffline();
        g.clearUsers(null);
    }
    
    private String getServer() {
        String serverDefault = settings.getString("serverDefault");
        String serverTemp = settings.getString("server");
        return !serverTemp.isEmpty() ? serverTemp : serverDefault;
    }
    
    private String getPorts() {
        String portDefault = settings.getString("portDefault");
        String portTemp = settings.getString("port");
        return !portTemp.isEmpty() ? portTemp : portDefault;
    }
    
    /**
     * Prepare connection using renametings and default server.
     * 
     * @return 
     */
    public final boolean prepareConnection() {
        return prepareConnection(getServer(), getPorts());
    }
    
    public boolean prepareConnection(boolean rejoinOpenChannels) {
        if (rejoinOpenChannels) {
            return prepareConnection(getServer(), getPorts(), null);
        } else {
            return prepareConnection();
        }
    }
    
    public final void prepareConnectionWithChannel(String channel) {
        prepareConnection(getServer(), getPorts(), channel);
    }
    
    public boolean prepareConnection(String server, String ports) {
        return prepareConnection(server, ports, settings.getString("channel"));
    }
    
    public final void prepareConnectionAnyChannel(String server, String ports) {
        String channel = null;
        if (c.getChannelsToRejoin().isEmpty()) {
            channel = settings.getString("channel");
        }
        prepareConnection(server, ports, channel);
    }
    
    /**
     * Prepares the connection while getting everything from the renametings,
     * except the server/port.
     *
     * @param server
     * @param ports
     * @return
     */
    public boolean prepareConnection(String server, String ports, String channel) {
        String username = settings.getString("username");
        String password = settings.getString("password");
        boolean usePassword = settings.getBoolean("usePassword");
        String token = settings.getString("token");
        
        String login = "oauth:"+token;
        if (token.isEmpty()) {
            login = "";
        }
        
        if (usePassword) {
            login = password;
            LOGGER.info("Using password instead of token.");
        }
        
        return prepareConnection(username,login,channel,server, ports);
    }
    
    /**
     * Prepare connection using given credentials and channel, but use default
     * server.
     * 
     * @param name
     * @param password
     * @param channel
     * @return 
     */
//    public boolean prepareConnection(String name, String password, String channel) {
//        return prepareConnection(name, password, channel, getServer(), getPorts());
//    }
    
    /**
     * Prepares the connection to the given channel with the given credentials.
     * 
     * This does stuff that should only be done once, unless the given parameters
     * change. So this shouldn't be repeated for just reconnecting.
     * 
     * @param name The username to use for connecting.
     * @param password The password to connect with.
     * @param channel The channel(s) to join after connecting, if this is null
     * then it rejoins the channels that are open or still waiting to be
     * joined (if any)
     * @param server The server to connect to.
     * @param ports The port to connect to.
     * @return true if no formal error occured, false otherwise
     */
    public boolean prepareConnection(String name, String password,
            String channel, String server, String ports) {
        
        fixServer = false;
        
        if (c.getState() > Irc.STATE_OFFLINE) {
            g.showMessage("Cannot connect: Already connected.");
            return false;
        }
        
        if (name == null || name.isEmpty() || password == null || password.isEmpty()) {
            g.showMessage(Language.getString("connect.error.noLogin"));
            showConnectDialogIfMissing();
            return false;
        }
        
        String[] autojoin;
        Set<String> channelsToRejoin = c.getChannelsToRejoin();
        if (channel == null) {
            autojoin = new String[channelsToRejoin.size()];
            channelsToRejoin.toArray(autojoin);
        } else {
            autojoin = Helper.parseChannels(channel);
        }
        if (autojoin.length == 0) {
            g.showMessage(Language.getString("connect.error.noChannel"));
            showConnectDialogIfMissing();
            return false;
        }
        
        if (server == null || server.isEmpty()) {
            g.showMessage("Invalid server specified.");
            return false;
        }
        
        closeAllChannelsExcept(autojoin);
        
        settings.setString("username", name);
        if (channel != null) {
            settings.setString("channel", channel);
        }
        api.requestUserId(Helper.toStream(autojoin));
//        api.getEmotesByStreams(Helper.toStream(autojoin)); // Removed
        c.connect(server, ports, name, password, autojoin);
        return true;
    }
    
    private void showConnectDialogIfMissing() {
        if (settings.getBoolean("connectDialogIfMissing")) {
            g.openConnectDialog(null);
        }
    }
    
    public void disconnect() {
        c.disconnect();
    }
    
    public void joinChannels(Set<String> channels) {
        c.joinChannels(channels);
    }
    
    public void joinChannel(String channels) {
        c.joinChannel(channels);
    }
    
    public int getState() {
        return c.getState();
    }

    /**
     * Directly entered into the input box or entered by Custom Commands.
     * 
     * This must be safe input (i.e. input directly by the local user) because
     * this can execute all kind of commands.
     * 
     * @param room
     * @param commandParameters
     * @param text 
     */
    public void textInput(Room room, String text, Parameters commandParameters) {
        if (text.isEmpty()) {
            return;
        }
        Debugging.println("textinput", "'%s' in %s (%s)", text, room, commandParameters);
        text = g.replaceEmojiCodes(text);
        String channel = room.getChannel();
        if (text.startsWith("//")) {
            anonCustomCommand(room, text.substring(1), commandParameters);
        }
        else if (text.startsWith("/")) {
            commandInput(room, text, commandParameters);
        }
        else if (!checkRejectTimedMessage(room, commandParameters)) {
            if (c.onChannel(channel)) {
                sendMessage(channel, text, true);
            }
            else if (channel.startsWith("$")) {
                w.whisperChannel(channel, text);
            }
            else if (channel.startsWith("*")) {
                c.sendCommandMessage(channel, text, "> "+text);
            }
            else {
                // For testing:
                // (Also creates a channel with an empty string)
                if (Chatty.DEBUG) {
                    User user = c.getUser(room.getChannel(), "test");
                    if (testUser.getRoom().equals(room)) {
                        user = testUser;
                    }
                    g.printMessage(user,text,false);
                } else {
                    g.printLine("Not in a channel");
                }
            }
        }     
    }
    
    private void sendMessage(String channel, String text) {
        if (c.onChannel(channel, true)) {
            sendMessage(channel, text, false);
        }
    }
    
    /**
     * 
     * @param channel
     * @param text
     * @param allowCommandMessageLocally Commands like !highlight, which
     * normally only working for received messages, will be triggered when
     * sending a message as well
     */
    private void sendMessage(String channel, String text, boolean allowCommandMessageLocally) {
        if (sendAsReply(channel, text)) {
            return;
        }
        String tempMsgId = sendMessageManager.sendApiMessage(channel, text, null, false);
        User user = c.localUserJoined(channel);
        g.printMessage(user, text, false, MsgTags.create("chatty-temp-msg-id", tempMsgId));
        if (allowCommandMessageLocally) {
            modCommandAddStreamHighlight(user, text, MsgTags.EMPTY);
        }
    }

    /**
     * Resend a message that previously failed with an uncertain
     * (connection-level) error, triggered by clicking the "Resend" link
     * shown next to that error.
     */
    public void resendMessage(String tempMsgId) {
        sendMessageManager.resend(tempMsgId);
    }

    /**
     * Approve a message held by AutoMod.
     *
     * @param msgId The id of the held message
     */
    public void approveAutoModMessage(String msgId) {
        autoModCommandHelper.approve(null, msgId);
    }

    /**
     * Deny a message held by AutoMod.
     *
     * @param msgId The id of the held message
     */
    public void denyAutoModMessage(String msgId) {
        autoModCommandHelper.deny(null, msgId);
    }

    /**
     * Check if the message should be sent as a reply.
     * 
     * @param channel The channel to send the message to (not null)
     * @param text The text to send (not null)
     * @return true if the message was handled by this method, false if it
     * should be sent normally
     */
    private boolean sendAsReply(String channel, String text) {
        boolean restricted = settings.getBoolean("mentionReplyRestricted");
        boolean doubleAt = text.startsWith("@@");
        if (doubleAt || (!restricted && text.startsWith("@"))) {
            String[] split = text.split(" ", 2);
            // Min username length may be 1 or 2, depending on @@ or @
            if (split.length == 2 && split[0].length() > 2 && !split[1].isEmpty()) {
                String username = split[0].substring(doubleAt ? 2 : 1);
                String actualMsg = split[1];
                User user = c.getExistingUser(channel, username);
                if (user != null) {
                    SelectReplyMessage.settings = settings;
                    SelectReplyMessageResult result = SelectReplyMessage.show(user);
                    if (result.action() != SelectReplyMessageResult.Action.SEND_NORMALLY) {
                        // Should not send normally, so return true
                        if (result.action() == SelectReplyMessageResult.Action.REPLY) {
                            sendReply(channel, actualMsg, username, result.atMsgId(), result.atMsg());
                        }
                        else {
                            g.insert(text, false);
                        }
                        return true;
                    }
                }
            }
        }
        return false;
    }
    
    /**
     * Send a reply.
     * 
     * @param channel The channel to send to (not null)
     * @param text The text to send (not null)
     * @param atUsername The username to address (not null)
     * @param atMsgId The msg-id to use as reply thread parent (not null)
     * @param atMsg The parent msg text (may be null, if responding to the
     * parent id of a thread, not as a first response)
     */
    private void sendReply(String channel, String text, String atUsername, String atMsgId, String atMsg) {
        String tempMsgId = sendMessageManager.sendApiMessage(channel, text, atMsgId, false);
        MsgTags tags = MsgTags.create(
                "reply-parent-msg-id", atMsgId,
                // Could be used later on to attach actual msg id to message in chat
                "chatty-temp-msg-id", tempMsgId);
        User user = c.localUserJoined(channel);
        String localOutputText = text;
        if (!text.startsWith("@")) {
            localOutputText = String.format("@%s %s",
                                            atUsername, text);
        }
        g.printMessage(user, localOutputText, false, tags);
    }
    
    public boolean isOwnUsername(String name) {
        String ownUsername = getUsername();
        return ownUsername != null && ownUsername.equalsIgnoreCase(name);
    }
    
    private boolean checkRejectTimedMessage(Room room, Parameters parameters) {
        User localUser = getLocalUser(room.getChannel());
        boolean isTimed = parameters != null
                            && parameters.hasKey(TimerCommand.TIMER_PARAMETERS_KEY);
        boolean rejected = isTimed &&
                            (
                                !Helper.isRegularChannelStrict(room.getChannel())
                                || localUser == null
                                || !localUser.hasModeratorRights()
                                || parameters.hasKey(TimerCommand.TIMER_PARAMETERS_KEY_CHANGED_CHANNEL)
                            );
        if (rejected) {
            g.printSystem(room, "Could not send timed message (not a moderator or invalid channel)");
        }
        return rejected;
    }
    
    private boolean rejectTimedMessage(String command, Room room, Parameters parameters) {
        boolean rejected = parameters != null && parameters.hasKey(TimerCommand.TIMER_PARAMETERS_KEY);
        if (rejected) {
            g.printSystem(room, "Could not send timed message (command /"+command+" not allowed)");
            g.printTimerLog("Could not send timed message (command /"+command+" not allowed): "+parameters.getArgs());
        }
        return rejected;
    }
    
    /**
     * Checks if the given channel should be open.
     * 
     * @param channel The channel name
     * @return 
     */
    public boolean isChannelOpen(String channel) {
        return c.isChannelOpen(channel);
    }
    
    public boolean isChannelJoined(String channel) {
        return c.onChannel(channel, false);
    }
    
    public void updateStreamInfoChannelOpen(String channel) {
        StreamInfo streamInfo = api.getCachedStreamInfo(Helper.toStream(channel));
        if (streamInfo != null) {
            streamInfo.setIsOpen(c.isChannelOpen(channel));
        }
    }
    
    public boolean isUserlistLoaded(String channel) {
        return c.isUserlistLoaded(channel);
    }
    
    /**
     * Execute a command from input, which means the text starts with a '/',
     * followed by the command name and comma-separated arguments.
     * 
     * Use {@link #commandInput(Room, String, Parameters)} to carry over extra
     * parameters.
     * 
     * @param room The room context
     * @param text The raw text
     * @return 
     */
    public boolean commandInput(Room room, String text) {
        return commandInput(room, text, null);
    }
    
    /**
     * Execute a command from input, which means the text starts with a '/',
     * followed by the command name and comma-separated arguments.
     * 
     * @param room The room context
     * @param text The raw text
     * @param parameters The parameters to carry over (args will be overwritten)
     * @return 
     */
    public boolean commandInput(Room room, String text, Parameters parameters) {
        String[] split = text.split(" ", 2);
        String command = split[0].substring(1);
        String args = null;
        if (split.length == 2) {
            args = split[1];
        }
        
        // Overwrite args in Parameters with current
        if (parameters == null) {
            parameters = Parameters.create(args);
        } else {
            parameters.putArgs(args);
        }
        return command(room, command, parameters);
    }
    
    /**
     * Executes the command with the given name, which can be a built-in or
     * Custom command, with no parameters.
     * 
     * @param room The room context
     * @param command The command name (no leading /)
     * @return 
     */
    public boolean command(Room room, String command) {
        return command(room, command, Parameters.create(null));
    }
    
    /**
     * Executes the command with the given name, which can be a built-in or
     * Custom Command.
     *
     * @param room      The room context
     * @param command   The command name (no leading /)
     * @param parameter The parameter, can be null
     */
    public void command(Room room, String command, String parameter) {
        command(room, command, Parameters.create(parameter));
    }
    

    /**
     * Check a clip duration against the range Twitch's Create Clip endpoint
     * accepts.
     *
     * @param seconds The duration in seconds
     * @return true if 5 to 60 seconds (inclusive)
     */
    static boolean isValidClipDuration(long seconds) {
        return seconds >= 5 && seconds <= 60;
    }

    /**
     * Parse a clip duration such as "30" or "1m".
     *
     * @param text The duration text, may be null
     * @return The duration in seconds, or -1 if it can't be parsed
     */
    static long parseClipDuration(String text) {
        try {
            return DateTime.parseDurationSeconds(text);
        }
        catch (NumberFormatException ex) {
            return -1;
        }
    }
    
    private void addCommands() {
        
        //---------------
        // Connection/IRC
        //---------------
        commands.add("quit", p -> c.quit());
        commands.add("server", p -> commandServer(p.getArgs()));
        commands.add("reconnect", p -> commandReconnect());
        commands.add("connection", p -> g.printLine(p.room(), c.getConnectionInfo()));
        commands.add("join", p -> commandJoinChannel(p.getArgs()));
        commands.add("part", p -> commandPartChannel(p.getChannel()), "close");
        commands.add("rejoin", p -> commandRejoinChannel(p.getChannel()));
        commands.add("raw", p -> {
            if (rejectTimedMessage("raw", p.room(), p.parameters())) {
                return;
            }
            if (p.hasArgs()) {
                c.sendRaw(p.getArgs());
            }
        });
        commands.add("me", p -> {
            if (checkRejectTimedMessage(p.room(), p.parameters())) {
                return;
            }
            commandActionMessage(p.getChannel(), p.getArgs());
        });
        commands.add("say", p -> {
            if (checkRejectTimedMessage(p.room(), p.parameters())) {
                return;
            }
            if (p.hasArgs()) {
                sendMessage(p.getChannel(), p.getArgs());
            }
            else {
                g.printLine(p.room(), "Usage: /say <message>");
            }
        });
        commands.add("msg", p -> {
            if (rejectTimedMessage("msg", p.room(), p.parameters())) {
                return;
            }
            commandCustomMessage(p.getArgs());
        });
        commands.add("msgreply", p -> {
            if (checkRejectTimedMessage(p.room(), p.parameters())) {
                return;
            }
            if (p.parameters().notEmpty("nick", "msg-id", "msg") && p.hasArgs()) {
                    String atUsername = p.parameters().get("nick");
                    String atMsgId = p.parameters().get("msg-id");
                    String atMsg = p.parameters().get("msg");
                    String msg = p.getArgs();
                    sendReply(p.getChannel(), msg, atUsername, atMsgId, atMsg);
            }
            else {
                g.printLine("Invalid reply parameters");
            }
        }, "msgreplythread");
        commands.add("w", p -> {
            if (rejectTimedMessage("w", p.room(), p.parameters())) {
                return;
            }
            w.whisperCommand(p.getArgs(), false);
        });
        commands.add("changeToken", p -> g.changeToken(p.getArgs()));
        //------------
        // System/Util
        //------------
        commands.add("dir", p -> g.printSystem("Settings directory: "+Chatty.getPathInfo(PathType.SETTINGS)));
        commands.add("wdir", p -> g.printSystem("Working directory: "+Chatty.getPathInfo(PathType.WORKING)));
        commands.add("opendir", p -> MiscUtil.openFile(Chatty.getPath(PathType.SETTINGS), g));
        commands.add("openwdir", p -> MiscUtil.openFile(Chatty.getPath(PathType.WORKING), g));
        commands.add("showJarDir", p -> {
            Path path = Stuff.determineJarPath();
            if (path != null) {
                g.printSystem("JAR directory: "+path.getParent());
            }
            else {
                g.printSystem("JAR directory unknown");
            }
        });
        commands.add("openJarDir", p -> {
            Path path = Stuff.determineJarPath();
            if (path != null) {
                MiscUtil.openFile(path.getParent().toFile(), g);
            }
            else {
                g.printSystem("JAR directory unknown");
            }
        });
        commands.add("showBackupDir", p -> g.printSystem("Backup directory: "+Chatty.getPathInfo(PathType.BACKUP)));
        commands.add("openBackupDir", p -> MiscUtil.openFile(Chatty.getPathCreate(PathType.BACKUP), g));
        commands.add("showTempDir", p -> g.printSystem("System Temp directory: "+Chatty.getTempDirectory()));
        commands.add("openTempDir", p -> MiscUtil.openFile(new File(Chatty.getTempDirectory()), g));
        commands.add("showDebugDir", p -> g.printSystem("Debug Log Directory: "+Chatty.getPathInfo(PathType.DEBUG)));
        commands.add("openDebugDir", p -> MiscUtil.openFile(Chatty.getPath(PathType.DEBUG), g));
        commands.add("showLogDir", p -> g.printSystem("Chat Log Directory: " + Chatty.getPathInfo(PathType.LOGS)));
        commands.add("openLogDir", p -> {
            if (chatLog.getPath() != null) {
                MiscUtil.openFile(chatLog.getPath().toAbsolutePath().toFile(), g);
            }
            else {
                g.printSystem("Invalid Chat Log Directory");
            }
        });
        commands.add("showJavaDir", p -> g.printSystem("JRE directory: "+System.getProperty("java.home")));
        commands.add("openJavaDir", p -> MiscUtil.openFile(new File(System.getProperty("java.home")), g));
        commands.add("showFallbackFontDir", p -> {
            Path path = Paths.get(System.getProperty("java.home"), "lib", "fonts", "fallback");
            g.printSystem("Fallback font directory (may not exist yet): "+path);
        });
        commands.add("openFallbackFontDir", p -> {
            Path path = Paths.get(System.getProperty("java.home"), "lib", "fonts", "fallback");
            if (Files.exists(path)) {
                MiscUtil.openFile(path.toFile(), g);
            } else {
                path = path.getParent();
                g.showPopupMessage("Fallback font folder does not exist. Create a folder called 'fallback' in '"+path+"'.");
                MiscUtil.openFile(path.toFile(), g);
            }
        });
        commands.add("copy", p -> MiscUtil.copyToClipboard(p.getArgs()));
        commands.add("releaseInfo", p -> g.openReleaseInfo());
        commands.add("echo", p -> {
            if (p.hasArgs()) {
                g.printLine(p.room(), p.getArgs());
            } else {
                g.printLine(p.room(), "Invalid parameters: /echo <message>");
            }
        });
        commands.add("echoall", p -> {
            if (p.hasArgs()) {
                g.printLineAll(p.getArgs());
            } else {
                g.printLine("Invalid parameters: /echoall <message>");
            }
        });
        commands.add("uptime", p -> g.printSystem("Chatty has been running for "+Chatty.uptime()));
        commands.add("appinfo", p -> g.printSystem(LogUtil.getAppInfo()+" [Connection] "+c.getConnectionInfo()));
        commands.add("timer", p -> {
            TimerResult result = timerCommand.command(p.getArgs(), p.room(), p.parameters());
            if (result.message() != null) {
                g.printSystemMultline(null, result.message());
                g.printTimerLog(result.message());
            }
        });
        commands.add("exportText", p -> {
            CommandParsedArgs args = p.parsedArgs(2);
            if (args != null) {
                String file = args.get(0);
                String text = args.hasOption("n")
                            ? args.get(1).replace("\\n", "\n")
                            : args.get(1);
                boolean append = args.hasOption("a");
                if (args.hasOption("A")) {
                    text += "\n";
                    append = true;
                }
                if (args.hasOption("L")) {
                    text = "\n"+text;
                    append = true;
                }
                boolean success = MiscUtil.exportText(file, text, append);
                if (success) {
                    if (!args.hasOption("s")) {
                        g.printSystem("File written successfully.");
                    }
                }
                else {
                    g.printSystem("Failed to write file, see debug log.");
                }
            }
            else {
                g.printSystem("Usage: /exportText <fileName> <text>");
            }
        });
        commands.add("clearUserMessages", p -> {
            CommandParsedArgs a = p.parsedArgs(0);
            String chan = p.getChannel();
            boolean numOnly = false;
            if (a != null) {
                chan = a.hasOption("a") ? null : p.getChannel();
                numOnly = a.hasOption("n");
            }
            int result = c.clearLines(chan, numOnly);
            g.printSystem(p.room(), String.format("%s of %d users in %s",
                    numOnly ? "Reset number of messages" : "Cleared message history",
                    result,
                    chan != null ? chan : "all channels"));
        });
        commands.add("logAudioInfo", p -> Sound.logAudioSystemInfo());
        
        //-----------------------
        // Settings/Customization
        //-----------------------
        commands.add("set", p -> g.printSystem(settings.setTextual(p.getArgs(), true)));
        commands.add("set2", p -> g.printSystem(settings.setTextual(p.getArgs(), false)));
        commands.add("setSwitch", p -> g.printSystem(settings.setSwitchTextual(p.getArgs(), true)));
        commands.add("setSwitch2", p -> g.printSystem(settings.setSwitchTextual(p.getArgs(), false)));
        commands.add("setList", p -> g.printSystem(settings.setListTextual(p.getArgs())));
        commands.add("get", p -> g.printSystem(settings.getTextual(p.getArgs())));
        commands.add("clearsetting", p -> g.printSystem(settings.clearTextual(p.getArgs())));
        commands.add("reset", p -> g.printSystem(settings.resetTextual(p.getArgs())));
        commands.add("add", p -> g.printSystem(settings.addTextual(p.getArgs(), true)));
        commands.add("add2", p -> g.printSystem(settings.addTextual(p.getArgs(), false)));
        commands.add("addUnique", p -> g.printSystem(settings.addUniqueTextual(p.getArgs(), true)));
        commands.add("addUnique2", p -> g.printSystem(settings.addUniqueTextual(p.getArgs(), false)));
        commands.add("remove", p -> g.printSystem(settings.removeTextual(p.getArgs(), true)));
        commands.add("remove2", p -> g.printSystem(settings.removeTextual(p.getArgs(), false)));
        commands.add("setcolor", p -> {
            if (p.hasArgs()) {
                g.setColor(p.getArgs());
            }
        });
        commands.add("setname", p -> g.printLine(customNames.commandSetCustomName(p.getArgs())));
        commands.add("resetname", p -> g.printLine(customNames.commandResetCustomname(p.getArgs())));
        commands.add("customCompletion", p -> commandCustomCompletion(p.getArgs()));
        commands.add("ab", p -> g.printSystem("[Addressbook] "
                +addressbook.command(p.hasArgs() ? p.getArgs() : "")), "users");
        commands.add("abimport", p -> {
            g.printSystem("[Addressbook] Importing from file..");
            addressbook.importFromFile();
        });
        
        //-------
        // Ignore
        //-------
        commands.add("ignore", p -> commandSetIgnored(p.getArgs(), null, true));
        commands.add("unIgnore", p -> commandSetIgnored(p.getArgs(), null, false));
        commands.add("ignoreChat", p -> commandSetIgnored(p.getArgs(), "chat", true));
        commands.add("unignoreChat", p -> commandSetIgnored(p.getArgs(), "chat", false));
        commands.add("ignoreWhisper", p -> commandSetIgnored(p.getArgs(), "whisper", true));
        commands.add("unignoreWhisper", p -> commandSetIgnored(p.getArgs(), "whisper", false));
        //--------------
        // Emotes/Images
        //--------------
        commands.add("ffz", p -> {
            if (p.hasArgs() && p.getArgs().startsWith("following")) {
                commandFFZFollowing(p.room().getOwnerChannel(), p.getArgs());
            } else {
                commandFFZ(p.room().getOwnerChannel());
            }
        });
        commands.add("ffzws", p -> g.printSystem("[FFZ-WS] Status: "+frankerFaceZ.getWsStatus()));
        commands.add("pubsubstatus", p -> g.printSystem("[PubSub] Removed"));
        commands.add("refresh", p -> commandRefresh(p.room().getOwnerChannel(), p.getArgs()));
        commands.add("clearimagecache", p -> {
            g.printLine("Clearing image cache (this can take a few seconds)");
            int result = ImageCache.clearCache(null);
            if (result == -1) {
                g.printLine("Failed clearing image cache.");
            } else {
                g.printLine(String.format("Deleted %d image cache files",
                        result));
            }
        });
        commands.add("clearemotecache", p -> {
            g.printLine("Clearing Emoticon image cache for type "+p.getArgs()+".");
            int result = ImageCache.clearCache("emote_"+p.getArgs());
            if (result == -1) {
                g.printLine("Failed clearing image cache.");
            } else {
                g.printLine(String.format("Deleted %d image cache files",
                        result));
            }
        });
        
        //------
        // Other
        //------
        commands.add("follow", p -> commandFollow(p.getChannel(), p.getArgs()));
        commands.add("unfollow", p -> commandUnfollow(p.getChannel(), p.getArgs()));
        commands.add("favorite", p -> {
            Favorite result;
            if (!p.hasArgs()) {
                result = channelFavorites.addFavorite(p.getChannel());
            } else {
                result = channelFavorites.addFavorite(p.getArgs());
            }
            if (result != null) {
                g.printSystem("Added '"+result+"' to favorites");
            } else {
                g.printSystem("Failed adding favorite");
            }
        });
        commands.add("unfavorite", p -> {
            Favorite result;
            if (!p.hasArgs()) {
                result = channelFavorites.removeFavorite(p.getChannel());
            } else {
                result = channelFavorites.removeFavorite(p.getArgs());
            }
            if (result != null) {
                g.printSystem("Removed '"+result+"' from favorites");
            } else {
                g.printSystem("Failed removing favorite");
            }
        });
        commands.add("automod_approve", p -> autoModCommandHelper.approve(p.getChannel(), p.getArgs()));
        commands.add("automod_deny", p -> autoModCommandHelper.deny(p.getChannel(), p.getArgs()));
        commands.add("marker", p -> commandAddStreamMarker(p.room(), p.getArgs()));
        commands.add("createClip", p -> {
            String title = null;
            long durationSeconds = -1;
            CommandParsedArgs args;
            if (p.parsedArgs(0, 0).hasOption("t")) {
                args = p.parsedArgs(2, 1);
                if (args != null) {
                    durationSeconds = parseClipDuration(args.get(0, null));
                    title = args.get(1, null);
                }
                if (args == null || !isValidClipDuration(durationSeconds)) {
                    g.printLine(p.room(), "Invalid parameters: /createClip [-t <duration>] [<title>]");
                    return;
                }
            }
            else {
                args = p.parsedArgs(1, 0);
                if (args != null) {
                    title = args.get(0, null);
                }
            }
            api.subscribe(ResultManager.Type.CREATE_CLIP, commands, (CreateClipResult) (editUrl, viewUrl, error) -> {
                if (error != null) {
                    g.printLine(p.room(), error);
                }
                else {
                    // Update indices when changing info text
                    MsgTags tags = MsgTags.createLinks(
                            new MsgTags.Link(MsgTags.Link.Type.URL, editUrl, 14, 22));
                    g.printInfo(p.room(), "Clip created (Edit Clip): "+viewUrl, tags);
                }
            });
            api.createClip(p.room().getStream(), title, durationSeconds);
        });
        c.addNewCommands(commands, this);
        commands.add("addStreamHighlight", p -> commandAddStreamHighlight(p.room(), p.getArgs()));
        commands.add("openStreamHighlights", p -> commandOpenStreamHighlights(p.room()));
        commands.add("triggerNotification", p -> {
            CommandParsedArgs args = p.parsedArgs(1);
            if (args != null) {
                String title = null;
                String text = args.get(0);
                if (args.hasOption("t")) {
                    List<String> split = StringUtil.split(text, ' ', '"', '"', 2, 1);
                    if (split.size() == 2) {
                        title = split.get(0);
                        text = split.get(1);
                    }
                }
                String item = "";
                if (args.hasOption("h")) {
                    item += " config:!notify";
                }
                if (args.hasOption("m")) {
                    item += " config:silent";
                }
                g.triggerCommandNotification(p.getChannel(), title, text, new Highlighter.HighlightItem(item));
            }
            else {
                g.printSystem("Usage: /triggerNotification [-hmt] <text>");
            }
        });
        commands.add("testNotification", p -> {
            String args = p.getArgs();
            if (args == null) {
                args = "";
            }
            String[] split = args.split("\\|\\|", 2);
            if (split.length == 2) {
                g.showTestNotification(null, split[0], split[1]);
            }
            else {
                g.showTestNotification(args, null, null);
            }
        });
        commands.add("clearChat", p -> g.clearChat());
        commands.add("resortUserlist", p -> g.resortUsers(p.room()));
        commands.add("proc", p -> g.printSystem("[Proc] "+ProcessManager.command(p.getArgs(),
                s -> g.printSystem("[ProcOutput] "+s))));
        commands.add("chain", p -> {
            List<String> commands = Helper.getChainedCommands(p.getArgs());
            if (commands.isEmpty()) {
                g.printSystem("No valid commands");
            }
            for (String chainedCommand : commands) {
                // Copy parameters so changing args in commandInput() doesn't
                // affect the following commands
                textInput(p.room(), chainedCommand, p.parameters().copy());
            }
        });
        commands.add("foreach", p -> {
            if (p.hasArgs()) {
                String[] split = Helper.getForeachParams(p.getArgs());
                if (split[0] == null) {
                    g.printSystem("No list specified for foreach");
                }
                else if (split[1] == null) {
                    g.printSystem("No command specified for foreach");
                }
                else {
                    String list = split[0];
                    String command = split[1];
                    String[] splitList = list.split(" ");
                    CustomCommand customCommand = CustomCommand.parse(command);
                    if (customCommand.hasError()) {
                        g.printSystem("Command specified for foreach is invalid");
                    }
                    else {
                        for (String item : splitList) {
                            Parameters param = Parameters.create(item);
                            /**
                             * Transfer this one if present. Not sure why not
                             * just all are copied (except for args), but
                             * keeping it like this at least doesn't change
                             * behaviour.
                             */
                            if (p.parameters().hasKey(TimerCommand.TIMER_PARAMETERS_KEY)) {
                                param.put(TimerCommand.TIMER_PARAMETERS_KEY, p.parameters().get(TimerCommand.TIMER_PARAMETERS_KEY));
                            }
                            Debugging.println("foreach", "Foreach command: %s Param: %s", customCommand, param);
                            anonCustomCommand(p.room(), customCommand, param);
                        }
                    }
                }
            }
            else {
                g.printSystem("Usage: /foreach [list] > [command]");
            }
        });
        commands.add("tts", "Text to Speech", p -> {
            TextToSpeechCommands.settings = settings;
            g.printSystem(TextToSpeechCommands.command(p));
        });
        commands.add("runin", p -> {
            String[] split;
            if (!p.hasArgs() || (split = p.getArgs().split(" ", 2)).length != 2) {
                g.printSystem("Usage: /runin [channel] [command]");
                return;
            }
            String chan = split[0];
            String command = split[1];
            if (Helper.isValidStream(chan)) {
                chan = Helper.toChannel(chan);
            }
            chan = StringUtil.toLowerCase(chan);
            /**
             * Whisper channels ($) don't count as "open" in the same way
             * regular channels do.
             */
            if (isChannelOpen(chan) || Helper.isValidWhisperChannel(chan)) {
                textInput(c.getRoomByChannel(chan), command, p.parameters().copy());
            }
            else {
                g.printSystem("Invalid channel: " + chan);
            }
        });
        commands.add("debug", p -> {
            if (rejectTimedMessage("debug", p.room(), p.parameters())) {
                return;
            }
            String[] split = p.getArgs().split(" ", 2);
            String actualCommand = split[0];
            String actualParamter = null;
            if (split.length == 2) {
                actualParamter = split[1];
            }
            testCommands(p.room(), actualCommand, actualParamter);
        });
    }
    
    /**
     * Executes the command with the given name, which can be a built-in or
     * Custom Command.
     *
     * @param room The room context
     * @param command The command name (no leading /)
     * @param parameters The parameters, can not be null
     * @return
     */
    public boolean command(Room room, String command, Parameters parameters) {
        String channel = room.getChannel();
        // Args could be null
        String parameter = parameters.getArgs();
        command = StringUtil.toLowerCase(command);
        
        if (commands.performCommand(command, room, parameters)) {
            // Already done if true
        }
        
        else if (TwitchCommands.isCommand(command)) {
            if (!checkRejectTimedMessage(room, parameters)) {
                c.command(channel, command, parameter, null);
            }
        }
        
        // Has to be tested last, so regular commands with the same name take
        // precedence
        else if (customCommands.containsCommand(command, room)) {
            customCommand(room, command, parameters);
        }
        
        else {
            g.printLine(Language.getString("chat.unknownCommand", command));
            return false;
        }
        return true;
    }
    
    private void testCommands(Room room, String command, String parameter) {
        String channel = room.getChannel();
        switch (command) {
            case "addchans" -> {
                String[] splitSpace = parameter.split(" ");
                String[] split2 = splitSpace[0].split(",");
                for (String chan : split2) {
                    g.printLine(c.getUser(chan, "test").getRoom(), "test");
                }
            }
            case "switchchan" -> g.switchToChannel(parameter);
            case "settestuser" -> {
                String[] split = parameter.split(" ");
                createTestUser(split[0], split[1]);
            }
            case "getemoteset" -> g.printLine(g.emoticons.getEmoticonsBySet(parameter).toString());
            case "testcolor" -> testUser.setColor(parameter);
            case "testupdatenotification" -> g.setUpdateAvailable("[test]", null);
            case "testnewevent" -> g.setSystemEventCount(Integer.valueOf(parameter));
            case "addevent" -> {
                String[] split = parameter.split(" ", 3);
                EventLog.addSystemEvent(split[0], split[1], split[2]);
            }
            case "addevent2" -> {
                String[] split = parameter.split(" ", 3);
                new Thread(() -> EventLog.addSystemEvent(split[0], split[1], split[2])).start();
            }
            case "removechan" -> g.removeChannel(parameter);
            case "tt" -> {
                String[] split = parameter.split(" ", 3);
                int repeats = Integer.parseInt(split[0]);
                int delay = Integer.parseInt(split[1]);
                String c = split[2];
                TestTimer.testTimer(this, room, c, repeats, delay);
            }

            //            System.out.println(users.getChannelsAndUsersByUserName(parameter));
            //        }
            //        else if (command.equals("insert2")) {
            //            g.printLine("ง");
            //        }
            case "bantest" -> {
                int duration = -1;
                String reason = "";
                if (parameter != null) {
                    String[] split = parameter.split(" ", 2);
                    duration = Integer.parseInt(split[0]);
                    if (split.length > 1) {
                        reason = split[1];
                    }
                }
                g.userBanned(testUser, duration, reason, null);
            }
            case "ban" -> {
                String[] split = parameter.split(" ", 3);
                int duration = -1;
                if (split.length > 1) {
                    duration = Integer.parseInt(split[1]);
                }
                String reason = "";
                if (split.length > 2) {
                    reason = split[2];
                }
                g.userBanned(c.getUser(channel, split[0]), duration, reason, null);
            }
            case "userjoined" -> c.userJoined("#test", parameter);
            case "echomessage" -> {
                String[] parts = parameter.split(" ");
//            g.printMessage(parts[0], testUser, parts[1], false, null, 0);
            }
            case "loadffz" -> frankerFaceZ.requestEmotes(parameter, true);
            case "testtw" -> g.showTokenWarning();
            case "tsonline" -> {
                testStreamInfo.set(parameter, new StreamCategory(null, "Game"), 123, -1, StreamType.LIVE);
                g.addStreamInfo(testStreamInfo);
            }
            case "tsoffline" -> {
                testStreamInfo.setOffline();
                g.addStreamInfo(testStreamInfo);
            }
            case "testspam" -> g.printLine("test" + spamProtection.getAllowance() + spamProtection.tryMessage());
            case "spamprotectioninfo" -> g.printSystem("Spam Protection: " + spamProtection);
            case "tsv" ->
                    testStreamInfo.set("Title", new StreamCategory(null, "Game"), Integer.parseInt(parameter), -1, StreamType.LIVE);
            case "tsvs" -> System.out.println(testStreamInfo.getViewerStats(true));
            case "tsaoff" -> {
                StreamInfo info = api.getStreamInfo(g.getActiveStream(), null);
                info.setOffline();
            }
            case "tsaon" -> {
                StreamInfo info = api.getStreamInfo(g.getActiveStream(), null);
                info.set("Test", new StreamCategory(null, "Game"), 12, System.currentTimeMillis() - 1000, StreamType.LIVE);
            }
            case "tss" -> {
                StreamInfo info = api.getStreamInfo(parameter, null);
                info.set("Test", new StreamCategory(null, "Game"), 12, System.currentTimeMillis() - 1000, StreamType.LIVE);
            }
            case "tston" -> {
                int viewers = 12;
                try {
                    viewers = Integer.parseInt(parameter);
                } catch (NumberFormatException ignored) {
                }
                StreamInfo info = api.getStreamInfo("tduva", null);
                info.set("Test 2", new StreamCategory(null, "Game"), viewers, System.currentTimeMillis() - 1000, StreamType.LIVE);
            }
            case "newstatus" -> g.setChannelNewStatus(parameter, "");
            case "refreshstreams" -> api.manualRefreshStreams();
            case "usericonsinfo" -> usericonManager.debug();
            case "userlisttest" -> {
//            g.printMessage("test1", testUser, "short message", false, null, 0);
//            g.printMessage("test2", testUser, "short message2", false, null, 0);
//            g.printCompact("test3", "MOD", testUser);
//            g.printCompact("test3", "MOD", testUser);
//            g.printCompact("test3", "MOD", testUser);
//            g.printCompact("test3", "MOD", testUser);
//            g.printCompact("test3", "MOD", testUser);
//            g.printCompact("test3", "MOD", testUser);
//            g.printCompact("test3", "MOD", testUser);
//            g.printMessage("test3", testUser, "longer message abc hmm fwef wef wef wefwe fwe ewfwe fwef wwefwef"
//                    + "fjwfjfwjefjwefjwef wfejfkwlefjwoefjwf wfjwoeifjwefiowejfef wefjoiwefj", false, null, 0);
//            g.printMessage("test3", testUser, "longer message abc hmm fwef wef wef wefwe fwe ewfwe fwef wwefwef"
//                    + "fjwfjfwjefjwefjwoeifjwefiowejfef wefjoiwefj", false, null, 0);
//            g.printMessage("test3", testUser, "longer wef wef wefwe fwe ewfwe fwef wwefwef"
//                    + "fjwfjfwjefjwefjwef wfejfkwlefjwoefjwf wfjwoeifjwefiowejfef wefjoiwefj", false, null, 0);
//            g.printCompact("test4", "MOD", testUser);
//            g.printCompact("test5", "MOD", testUser);
//            g.printCompact("test6", "MOD", testUser);
//            g.printCompact("test7", "MOD", testUser);
//            g.printCompact("test8", "MOD", testUser);
//            g.printCompact("test9", "MOD", testUser);
//            g.printMessage("test10", testUser, "longer message abc hmm fwef wef wef wefwe fwe ewfwe fwef wwefwef"
//                    + "fjwfjfwjefjwefjwef wfejfkwlefjwoefjwf wfjwoeifjwefiowejfef wefjoiwefj", false, null, 0);
            }
            case "requestfollowers" -> api.getFollowers(parameter, false);
            case "simulate2" -> c.simulate(parameter);
            case "simulate" -> {
                if (parameter.equals("bits")) {
                    parameter = "bits " + g.emoticons.getCheerEmotesString(null);
                } else if (parameter.equals("bitslocal")) {
                    parameter = "bits " + g.emoticons.getCheerEmotesString(Helper.toStream(channel));
                } else if (parameter.startsWith("bits ")) {
                    parameter = "bits " + parameter.substring("bits ".length());
                } else if (parameter.startsWith("emoji ")) {
                    int num = Integer.parseInt(parameter.substring("emoji ".length()));
                    StringBuilder b = new StringBuilder();
                    for (Emoticon emote : g.emoticons.getEmoji()) {
                        b.append(emote.code);
                        if (--num == 0) {
                            break;
                        }
                    }
                    parameter = "message " + b;
                } else if (parameter.startsWith("subbomb")) {
                    String gifter = parameter.equals("subbomb") ? "Gifter" : "Gifter2";
                    String secondParam = parameter.substring("subbomb".length());
                    int amount = 10;
                    try {
                        amount = Integer.parseInt(secondParam.trim());
                    } catch (NumberFormatException ignored) {
                    }
                    for (int i = 0; i < amount; i++) {
                        String raw = RawMessageTest.simulateIRC(channel, "subbomb recipient" + i, gifter);
                        c.simulate(raw);
                    }
                    return;
                } else if (parameter.startsWith("file ")) {
                    RawMessageTest.simulateFile(c, parameter.substring("file ".length()));
                }
                String raw = RawMessageTest.simulateIRC(channel, parameter, c.getUsername());
                if (raw != null) {
                    c.simulate(raw);
                }
            }
            case "c1" -> sendMessage(channel, (char) 1 + parameter);
            case "gc" -> {
                Runtime.getRuntime().gc();
                LogUtil.logMemoryUsage();
            }
            case "wsconnect" -> frankerFaceZ.connectWs();
            case "wsdisconnect" -> frankerFaceZ.disconnectWs();
            case "eventsubreconnect" -> eventSub.reconnect();
            case "simulateeventsub" -> eventSub.simulate(parameter);
            case "es_s" -> api.getEventSubSubs(s -> {
                LOGGER.info(s.total() + " " + s.getCountBySession());
                LOGGER.info(s.toString());
            });
            case "es_t" -> LOGGER.info(eventSub.getTopics());
            case "es_lt" -> eventSub.logActiveTopics();
            case "pf_s" -> LOGGER.info(pointsFeed.getStatus());
            case "repeat" -> {
                String[] split = parameter.split(" ", 2);
                int count = Integer.parseInt(split[0]);
                for (int i = 0; i < count; i++) {
//                commandInput(room, "/"+split[1]);
                }
            }
            case "loadsoferrors" -> {
                for (int i = 0; i < 10000; i++) {
                    SwingUtilities.invokeLater(() -> Helper.unhandledException());
                }
            }
            case "error" -> Helper.unhandledException();
            case "getuserid" -> {
                if (parameter == null) {
                    g.printSystem("Parameter required.");
                } else {
                    api.getUserIdAsap(r -> {
                        String result = r.getData().toString();
                        if (r.hasError()) {
                            result += " Error: " + r.getError();
                        }
                        g.printSystem(result);
                    }, parameter.split("[ ,]"));
                }
            }
            case "getuserids2" -> api.getUserIDsTest2(parameter);
            case "getuserids3" -> api.getUserIDsTest3(parameter);
            case "clearoldsetups" -> {
                Stuff.init();
                Stuff.clearOldSetups();
            }
            case "-" -> g.printSystem(Debugging.command(parameter));
            case "connection" -> c.debugConnection();
            case "clearoldcachefiles" -> ImageCache.deleteExpiredFiles();
            case "sha1" -> g.printSystem(ImageCache.sha1(parameter));
            case "letstakeabreak" -> {
                try {
                    Thread.sleep(Integer.parseInt(parameter));
                } catch (InterruptedException ex) {
                    Logger.getLogger(TwitchClient.class.getName()).log(Level.SEVERE, null, ex);
                }
            }
            case "infiniteloop" -> {
                while (true) {
                }
            }
            case "threadinfo" -> LogUtil.logThreadInfo();
            case "addusers" -> {
                String[] split = parameter.split(" ", 2);
                int amount = Integer.parseInt(split[0]);
                int messageAmount = Integer.parseInt(split[1]);
                for (int i = 0; i < amount; i++) {
                    User user = c.getUser(channel, "user" + i);
                    for (int m = 0; m < messageAmount; m++) {
                        user.addMessage("abc" + i + " " + m, false, "abc id" + i + " " + m);
                    }
                }
            }
            case "testr" -> api.test();
            case "joinlink" -> {
                MsgTags tags = MsgTags.createLinks(new MsgTags.Link(MsgTags.Link.Type.JOIN, Helper.toChannel("twitch"), "Join"));
                g.printInfo(c.getRoomByChannel(channel), "Join link:", tags);
            }
        }
    }
    
    public void anonCustomCommand(Room room, String text, Parameters parameters) {
        CustomCommand command = CustomCommand.parse(text);
        if (parameters == null) {
            parameters = Parameters.create(null);
        }
        anonCustomCommand(room, command, parameters);
    }
    
    public void anonCustomCommand(Room room, CustomCommand command, Parameters parameters) {
        if (command.hasError()) {
            g.printLine("Parse error: "+command.getSingleLineError());
            return;
        }
        if (room == null) {
            g.printLine("Custom command: Not on a channel");
            return;
        }
        customCommands.command(command, parameters, room, result -> {
            if (result == null) {
                g.printLine("Custom command: Insufficient parameters/data");
            }
            else if (result.isEmpty()) {
                g.printLine("Custom command: No action specified");
            }
            else {
                textInput(room, result, parameters);
            }
        });
    }
    
    public void customCommandLaunch(String commandAndParameters) {
        if (StringUtil.isNullOrEmpty(commandAndParameters)) {
            return;
        }
        LOGGER.info("Running launch command: "+commandAndParameters);
        String[] split = commandAndParameters.split(" ", 2);
        String commandName = split[0];
        Parameters p;
        if (split.length == 2) {
            p = Parameters.create(split[1]);
        }
        else {
            p = Parameters.create(null);
        }
        p.put("-cc", "true");
        // Probably safer, since it access state from the GUI
        SwingUtilities.invokeLater(() -> customCommand(g.getActiveRoom(), commandName, p));
    }
    
    public void customCommand(Room room, String command, Parameters parameters) {
        if (room == null) {
            g.printLine("Custom command: Not on a channel");
            return;
        }
        if (!customCommands.containsCommand(command, room)) {
            g.printLine("Custom command not found: "+command);
            return;
        }
        if (CustomCommands.getCustomCommandCount(parameters) > 2) {
            g.printLine(String.format("Stopped executing '%s' (too many nested Custom Commands)", command));
            return;
        }
        customCommands.command(command, parameters, room, result -> {
            if (result == null) {
                g.printLine("Custom command '" + command + "': Insufficient parameters/data");
            }
            else if (result.isEmpty()) {
                // This shouldn't actually happen if edited through the settings,
                // which should trim() out whitespace, so that the command won't
                // have a result if it's empty and thus won't be added as a command.
                // Although it can also happen if the command just contains a \
                // (which is interpreted as an escape character).
                g.printLine("Custom command '" + command + "': No action specified");
            }
            else {
                textInput(room, result, parameters);
            }
        });
    }
    
    /**
     * Adds or removes the name given in the parameter on the ignore list. This
     * is done for either regular ignores (chat) and/or whisper ignores
     * depending on the given type.
     * 
     * Outputs a message with the new state depending on whether any change (at
     * least one list was changed) occured or not.
     *
     * @param parameter The first word is used as name to ignore/unignore
     * @param type Can be "chat", "whisper" or null to affect both lists
     * @param ignore true to ignore, false to unignore
     */
    public void commandSetIgnored(String parameter, String type, boolean ignore) {
        if (parameter != null && !parameter.isEmpty()) {
            String[] split = parameter.split(" ");
            String name = StringUtil.toLowerCase(split[0]);
            String message = "";
            List<String> setting = new ArrayList<>();
            if (type == null || type.equals("chat")) {
                message = "in chat";
                setting.add("ignoredUsers");
            }
            if (type == null || type.equals("whisper")) {
                message = StringUtil.append(message, "/", "from whispering you");
                setting.add("ignoredUsersWhisper");
            }
            boolean changed = false;
            for (String s : setting) {
                if (ignore) {
                    if (settings.setAdd(s, name)) {
                        changed = true;
                    }
                } else {
                    if (settings.listRemove(s, name)) {
                        changed = true;
                    }
                }
            }
            if (changed) {
                if (ignore) {
                    g.printSystem(String.format("Ignore: '%s' now ignored %s",
                            name, message));
                } else {
                    g.printSystem(String.format("Ignore: '%s' no longer ignored %s",
                            name, message));
                }
            } else {
                if (ignore) {
                    g.printSystem(String.format("Ignore: '%s' already ignored %s",
                            name, message));
                } else {
                    g.printSystem(String.format("Ignore: '%s' not ignored %s",
                            name, message));
                }
            }
        } else {
            g.printSystem("Ignore: Invalid name");
        }
    }
    
    private void commandServer(String parameter) {
        if (parameter == null) {
            g.printLine("Usage: /server <address>[:port]");
            return;
        }
        String[] split = parameter.split(":");
        if (split.length == 1) {
            prepareConnectionAnyChannel(split[0], getPorts());
        } else if (split.length == 2) {
            prepareConnectionAnyChannel(split[0], split[1]);
        } else {
            g.printLine("Invalid format. Usage: /server <address>[:port]");
        }
    }
    
    /**
     * Command to join channel entered.
     * 
     * @param channelString 
     */
    public void commandJoinChannel(String channelString) {
        if (channelString == null) {
            channelString = "";
        }
        String[] channelList = Helper.parseChannels(channelString);
        if (channelList.length == 0) {
            g.printLine("No valid channel specified.");
        }
        else {
            c.joinChannels(new LinkedHashSet<>(Arrays.asList(channelList)));
        }
    }
    
    /**
     * Command to part channel entered.
     * 
     * @param channel 
     */
    private void commandPartChannel(String channel) {
        if (channel == null || channel.isEmpty()) {
            g.printLine("No channel to leave.");
        } else {
            closeChannel(channel);
        }
    }
    
    private void commandRejoinChannel(String channel) {
        if (channel == null || channel.isEmpty()) {
            g.printLine("No channel to rejoin.");
        } else {
            c.rejoinChannel(channel);
        }
    }

    /**
     * React to action message (/me) command and send message if on channel.
     * 
     * @param channel The channel to send the message to
     * @param message The message to send
     */
    private void commandActionMessage(String channel, String message) {
        if (message != null) {
            sendActionMessage(channel, message);
        } else {
            g.printLine("Usage: /me <message>");
        }
    }
    
    public void sendActionMessage(String channel, String message) {
        if (c.onChannel(channel, true)) {
            if (c.sendSpamProtectedMessage(channel, message, true)) {
                g.printMessage(c.localUserJoined(channel), message, true);
            } else {
                g.printLine("# Action Message not sent to prevent ban: " + message);
            }
        }
    }
    
    private void commandCustomMessage(String parameter) {
        if (parameter != null && !parameter.isEmpty()) {
            String[] split = parameter.split(" ", 2);
            if (split.length == 2) {
                String to = split[0];
                String message = split[1];
                c.sendSpamProtectedMessage(to, message, false);
                g.printLine(String.format("-> %s: %s", to, message));
                return;
            }
        }
        g.printSystem("Invalid parameters.");
    }
    
    public void commandReconnect() {
        if (c.disconnect()) {
            c.reconnect();
        } else {
            g.printLine("Could not reconnect.");
        }
    }
    
    public void updateLogin() {
        String username = settings.getString("username");
        String token = settings.getString("token");
        c.setLogin(username, "oauth:"+token);
        
        /**
         * Not sure if this makes sense, since topics may not be sent in the
         * first place when the required scopes weren't there.
         * 
         * Reconnecting IRC, which should now be automatic when changing token,
         * may sent those topics though.
         */
//        pubsub.updateToken(token);

        // Removed topics have a chance to reconnect
        eventSub.tokenUpdated();
    }
    
    private void commandCustomCompletion(String parameter) {
        String usage = "Usage: /customCompletion <add/set/remove> <item> <value>";
        if (parameter == null) {
            g.printLine(usage);
            return;
        }
        String[] split = parameter.split(" ", 3);
        if (split.length < 2) {
            g.printLine(usage);
        } else {
            String type = split[0];
            String key = split[1];
            if (type.equals("add") || type.equals("set")) {
                if (split.length < 3) {
                    g.printLine("Invalid number of parameters for adding completion item.");
                } else {
                    String value = split[2];
                    if (!type.equals("set") && settings.mapGet("customCompletion", key) != null) {
                        g.printLine("Completion item '"+key+"' already exists, use '/customCompletion set <key> <value>' to overwrite");
                    } else {
                        settings.mapPut("customCompletion", key, value);
                        g.printLine("Set custom completion '"+key+"' to '"+value+"'");
                    }
                }
            } else if (type.equals("remove")) {
                settings.mapRemove("customCompletion", key);
                g.printLine("Removed '"+key+"' from custom completion");
            } else {
                g.printLine(usage);
            }
        }
    }
    
    /**
     * Follows the stream given in the parameter, or the channel if no parameter
     * is given.
     * 
     * @param channel
     * @param parameter 
     */
    public void commandFollow(String channel, String parameter) {
        g.printSystem("Following/unfollowing has been removed from the Twitch API");
    }
    
    public void commandUnfollow(String channel, String parameter) {
        g.printSystem("Following/unfollowing has been removed from the Twitch API");
    }
    
    public void commandAddStreamHighlight(Room room, String parameter) {
        g.printLine(room, streamHighlights.addHighlight(room.getOwnerChannel(), parameter, null));
    }
    
    public void commandOpenStreamHighlights(Room room) {
        g.printLine(room, streamHighlights.openFile());
    }
    
    public void modCommandAddStreamHighlight(User user, String message, MsgTags tags) {
        // Stream Highlights
        String result = streamHighlights.modCommand(user, message, tags);
        if (result != null) {
            result = user.getDisplayNick() + ": " + result;
            if (settings.getBoolean("streamHighlightChannelRespond")) {
                sendMessage(user.getChannel(), result);
            } else {
                g.printLine(user.getRoom(), result);
            }
        }
    }
    
    public void commandAddStreamMarker(Room room, String description) {
        api.createStreamMarker(room.getStream(), description, error -> {
            String info = StringUtil.aEmptyb(description, "no description", "'%s'");
            if (error == null) {
                g.printLine("Stream marker created ("+info+")");
            } else {
                g.printLine("Failed to create stream marker ("+info+"): "+error);
            }
        });
    }
    
    private void commandRefresh(String channel, String parameter) {
        if (!Helper.isRegularChannel(channel)) {
            channel = null;
        }
        if (parameter == null) {
            g.printLine("Usage: /refresh <type> (see help)");
        } else if (parameter.equals("emoticons")) {
            g.printLine("Refreshing emoticons.. (this can take a few seconds)");
            refreshRequests.add("emoticons");
            //Emoticons.clearCache(Emoticon.Type.TWITCH);
            api.refreshEmotes();
        } else if (parameter.equals("bits")) {
            g.printLine("Refreshing bits..");
            refreshRequests.add("bits");
            api.getCheers(channel, true);
        } else if (parameter.equals("badges")) {
            if (!Helper.isValidChannel(channel)) {
                g.printLine("Must be on a channel to use this.");
            } else {
                g.printLine("Refreshing badges for " + channel + "..");
                refreshRequests.add("badges");
                api.getGlobalBadges(true);
                api.getRoomBadges(Helper.toStream(channel), true);
                OtherBadges.requestBadges(usericonManager::setThirdPartyIcons, true);
            }
        } else if (parameter.equals("ffz")) {
            if (channel == null || channel.isEmpty()) {
                g.printLine("Must be on a channel to use this.");
            } else {
                g.printLine("Refreshing FFZ emotes for "+channel+"..");
                refreshRequests.add("ffz");
                frankerFaceZ.requestEmotes(channel, true);
            }
        } else if (parameter.equals("ffzglobal")) {
            g.printLine("Refreshing global FFZ emotes..");
            refreshRequests.add("ffzglobal");
            frankerFaceZ.requestGlobalEmotes(true);
        } else if (parameter.equals("bttvemotes")) {
            g.printLine("Refreshing BTTV emotes..");
            refreshRequests.add("bttvemotes");
            bttvEmotes.requestEmotes(BTTVEmotes.GLOBAL, true);
            bttvEmotes.requestEmotes(channel, true);
        } else if (parameter.equals("7tv")) {
            g.printSystem("Refreshing 7TV emotes..");
            refreshRequests.add("seventv");
            if (!StringUtil.isNullOrEmpty(channel)) {
                sevenTV.requestEmotes(channel, true);
            }
            sevenTV.requestEmotes(null, true);
        } else if (parameter.equals("pinnedMessage")) {
            api.requestPinnedMessage(Helper.toStream(channel), null);
        } else {
            g.printLine("Usage: /refresh <type> (invalid type, see help)");
        }
    }
    
    public User getSpecialUser() {
        return c.getSpecialUser();
    }
    
    public Set<String> getEmotesetsByChannel(String channel) {
        return emotesetManager.getEmotesetsByChannel(channel);
    }
    
    private void commandFFZ(String channel) {
        Set<Emoticon> output;
        StringBuilder b = new StringBuilder();
        if (channel == null) {
            b.append("Global FFZ emotes: ");
            output = Emoticons.filterByType(g.emoticons.getGlobalTwitchEmotes(), Emoticon.Type.FFZ);
        } else {
            b.append("This channel's FFZ emotes: ");
            Set<Emoticon> emotes = g.emoticons.getEmoticonsByStream(Helper.toStream(channel));
            output = Emoticons.filterByType(emotes, Emoticon.Type.FFZ);
        }
        if (output.isEmpty()) {
            b.append("None found.");
        }
        String sep = "";
        for (Emoticon emote : output) {
            b.append(sep);
            b.append(emote.code);
            sep = ", ";
        }
        g.printLine(roomManager.getRoom(channel), b.toString());
    }
    
    private void commandFFZFollowing(String channel, String parameter) {
        String stream = Helper.toStream(channel);
        if (stream == null) {
            g.printSystem("FFZ: No valid channel.");
        } else if (!c.isRegistered()) {
            g.printSystem("FFZ: You have to be connected to use this command.");
        } else {
            if (!stream.equals(c.getUsername())) {
                g.printSystem("FFZ: You may only be able to run this command on your own channel.");
            }
            parameter = parameter.substring("following".length()).trim();
            frankerFaceZ.setFollowing(c.getUsername(), stream, parameter);
        }
    }

    /**
     * Add a debugmessage to the GUI. If the GUI wasn't created yet, add it
     * to a cache that is send to the GUI once it is created. This is done
     * automatically when a debugmessage is added after the GUI was created.
     * 
     * @param line 
     */
    public void debug(String line) {
        if (shuttingDown) {
            return;
        }
        synchronized(cachedDebugMessages) {
            if (g == null) {
                cachedDebugMessages.add("["+DateTime.currentTimeExact()+"] "+line);
            } else {
                if (!cachedDebugMessages.isEmpty()) {
                    g.printDebug("[Start of cached messages]");
                    for (String cachedLine : cachedDebugMessages) {
                        g.printDebug(cachedLine);
                    }
                    g.printDebug("[End of cached messages]");
                    // No longer used
                    cachedDebugMessages.clear();
                }
                g.printDebug(line);
            }
        }
    }
    
    public void debugFFZ(String line) {
        if (shuttingDown || g == null) {
            return;
        }
        g.printDebugFFZ(line);
    }
    
    public void debugPubSub(String line) {
        if (shuttingDown || g == null) {
            return;
        }
        g.printDebugPubSub(line);
    }
    
    public void debugEventSub(String line) {
        if (shuttingDown || g == null) {
            return;
        }
        g.printDebugEventSub(line);
    }
    
    /**
     * Output a warning to the user, instead of the debug window.
     * 
     * @param line 
     */
    public final void warning(String line) {
        if (shuttingDown) {
            return;
        }
        synchronized(cachedWarningMessages) {
            if (g == null) {
                cachedWarningMessages.add(line);
            } else {
                if (!cachedWarningMessages.isEmpty()) {
                    for (String cachedLine : cachedWarningMessages) {
                        g.printLine(cachedLine);
                    }
                    cachedWarningMessages.clear();
                }
                if (line != null) {
                    g.printLine(line);
                }
            }
        }
    }
    
    private void handleModAction(ModActionPayload data) {
        if (data.stream != null) {
            String channel = Helper.toChannel(data.stream);
            g.printModerationAction(data, data.created_by.equals(c.getUsername()));
            chatLog.modAction(data);

            boolean addedTargetUserInfo = false;
            
            User modUser = c.getUser(channel, data.created_by);
            modUser.addModAction(data);
            g.updateUserinfo(modUser);
            
            String bannedUsername = ModLogInfo.getBannedUsername(data);
            if (bannedUsername != null) {
                // If this is actually a ban, add info to banned user
                User bannedUser = c.getUser(channel, bannedUsername);
                bannedUser.addBanInfo(data);
                g.updateUserinfo(bannedUser);
                addedTargetUserInfo = true;
            }
            String unbannedUsername = ModLogInfo.getUnbannedUsername(data);
            if (unbannedUsername != null) {
                // Add info to unbanned user
                User unbannedUser = c.getUser(channel, unbannedUsername);
                int type = User.UnbanMessage.getType(data.moderation_action);
                unbannedUser.addUnban(type, data.created_by, data.getSourceChannel());
                g.updateUserinfo(unbannedUser);
                addedTargetUserInfo = true;
            }
            if (data.moderation_action.equals("warn")) {
                String warnedUsername = ModLogInfo.getTargetUsername(data);
                if (warnedUsername != null) {
                    User warnedUser = c.getUser(channel, warnedUsername);
                    String reason = ((ModActionPayload.Warn) data.action).getReason();
                    warnedUser.addWarning(reason, data.created_by);
                    g.updateUserinfo(warnedUser);
                    addedTargetUserInfo = true;
                }
            }
            
            if (!addedTargetUserInfo) {
                String targetUsername = ModLogInfo.getTargetUsername(data);
                if (targetUsername != null) {
                    User targetUser = c.getUser(channel, targetUsername);
                    targetUser.addModAction(data);
                    g.updateUserinfo(targetUser);
                }
            }
        }
    }
    
    private class EventSubResults implements EventSubListener {

        @Override
        public void messageReceived(chatty.util.api.eventsub.Message message) {
            if (message.data() instanceof RaidPayload raid) {
                String channel = Helper.toChannel(raid.fromLogin);
                String text = String.format("[Raid] Now raiding %s with %d viewers.",
                        raid.toLogin, raid.viewers);
                MsgTags tags = MsgTags.createLinks(new MsgTags.Link(MsgTags.Link.Type.JOIN, Helper.toChannel(raid.toLogin), "Join"));
                g.printOutgoingRaid(c.getRoomByChannel(channel), raid.toLogin, raid.viewers, text, tags);
            }
            String pollMessage = PollPayload.getPollMessage(message);
            if (pollMessage != null) {
                PollPayload poll = (PollPayload) message.data();
                g.printInfo(c.getRoomByChannel(Helper.toChannel(poll.stream)), pollMessage, MsgTags.EMPTY);
            }
            if (message.data() instanceof ShieldModePayload mode) {
                String channel = Helper.toChannel(mode.stream);
                ChannelState state = c.getChannelState(channel);
                state.setShieldMode(mode.enabled);
                String infoText = String.format("[Info] Shield mode turned %s (@%s)",
                        mode.enabled ? "on" : "off",
                        mode.moderatorLogin);
                g.printInfo(c.getRoomByChannel(channel), infoText, MsgTags.EMPTY);
                
                handleModAction(new ModActionPayload(
                        mode.enabled ? "shieldMode" : "shieldModeOff",
                        mode.moderatorLogin,
                        null,
                        mode.stream,
                        null));
            }
            if (message.data() instanceof ShoutoutPayload shoutout) {
                String channel = Helper.toChannel(shoutout.stream);
                // Message
                String infoText = String.format("[Shoutout] Was given to %s (@%s)",
                        shoutout.target_name,
                        shoutout.moderator_login);
                MsgTags tags = MsgTags.createLinks(new MsgTags.Link(MsgTags.Link.Type.JOIN, Helper.toChannel(shoutout.target_login), "Join"));
                g.printInfo(c.getRoomByChannel(channel), infoText, tags);
                // Mod Action
                handleModAction(new ModActionPayload(
                        "shoutout",
                        shoutout.moderator_login,
                        new ModActionPayload.Shoutout(shoutout.target_login),
                        shoutout.stream,
                        null));
            }
            if (message.data() instanceof ModActionPayload modAction) {
                if (c.isChannelOpen(Helper.toChannel(modAction.stream))) {
                    handleModAction(modAction);
                }
            }
            if (message.data() instanceof SuspiciousMessagePayload data) {
                if (c.isChannelOpen(Helper.toChannel(data.stream))) {
                    String channel = Helper.toChannel(data.stream);

                    User targetUser = c.getUser(channel, data.username);
                    g.printLowTrustUserInfo(targetUser, data);

                    targetUser.addLowTrust(data);
                    g.updateUserinfo(targetUser);
                }
            }
            if (message.data() instanceof SuspiciousUpdatePayload data) {

                String channel = Helper.toChannel(data.stream);
                    
                    handleModAction(new ModActionPayload(
                            data.treatment.id,
                            data.moderatorUsername,
                            new ModActionPayload.SuspiciousUpdate(data.treatment.id, data.targetUsername),
                            data.stream,
                            null));
                    
                    User targetUser = c.getUser(channel, data.targetUsername);
                    targetUser.addInfo("", data.makeInfo(), false, null);
                    g.updateUserinfo(targetUser);
            }
            if (message.data() instanceof WarningAcknowledgePayload data) {
                User user = c.getUser(Helper.toChannel(data.stream), data.username);
                user.addWarningAcknowledged();
                g.updateUserinfo(user);
                g.printModerationAction(
                        new ModActionPayload(
                                "acknowledge_warning", 
                                data.username, null, 
                                data.stream, null),
                        false);
            }
            if (message.data() instanceof UserMessageHeldPayload data) {
                if (c.isChannelOpen(Helper.toChannel(data.stream))) {
                    g.printLine(c.getRoomByChannel(Helper.toChannel(data.stream)), data.info);
                }
            }
            if (message.data() instanceof ChannelPointsRedemptionPayload data) {
                if (c.isChannelOpen(Helper.toChannel(data.stream))) {
                    User user = c.getUser(Helper.toChannel(data.stream), data.redeemedByUsername);
                    // Uses added source and reward id for merging
                    String text = makePointsText(data.redeemedByUsername, data.rewardTitle, data.rewardCost);
                    g.printPointsNotice(user, text, data.attachedMsg,
                                        MsgTags.create("chatty-source", "eventsub",
                                                       "custom-reward-id", data.rewardId),
                                        data.redemptionId, data.isUpdate, data.status);
                }
            }
        }

        @Override
        public void info(String info) {
            g.printDebugEventSub(info);
            Logging.logEventSub(info);
        }
        
    }
    
    private class PointsFeedResults implements PointsFeed.Listener {
        
        @Override
        public void onRedemption(String stream, RewardRedemption redemption) {
            pointsRedeemed(stream, redemption);
        }
        
        @Override
        public void onAdStarted(String stream, AdStart ad) {
            g.printAdStarted(stream, ad.text());
        }
        
    }
    
    private Set<PointsFeed.Topic> getEnabledPointsFeedTopics() {
        Set<PointsFeed.Topic> result = EnumSet.noneOf(PointsFeed.Topic.class);
        if (settings.getBoolean("pointsFeed")) {
            result.add(PointsFeed.Topic.REDEEMS);
        }
        if (settings.getBoolean("adStartMessage") || settings.getBoolean("activityFeed")) {
            result.add(PointsFeed.Topic.ADS);
        }
        return result;
    }
    
    private void pointsRedeemed(String stream, RewardRedemption redemption) {
        // Also for showing the reward name if only the chat message is received
        settings.mapPut("rewards", redemption.rewardId(), redemption.title());
        String channel = Helper.toChannel(stream);
        if (c.isChannelOpen(channel)) {
            User user = c.getUser(channel, redemption.login());
            String text = makePointsText(redemption.displayName(), redemption.title(), redemption.cost());
            // Same tags as for EventSub, for merging with the chat message
            g.printPointsNotice(user, text, redemption.text(),
                                MsgTags.create("chatty-source", "eventsub",
                                               "custom-reward-id", redemption.rewardId()),
                                redemption.id(), false, null);
        }
    }
    
    static String makePointsText(String name, String title, int cost) {
        return String.format("%s redeemed %s (%,d)", name, title, cost);
    }
    
    /**
     * Redirects request results from the API.
     */
    private class TwitchApiResults implements TwitchApiResultListener {
        
        @Override
        public void receivedEmoticons(EmoticonUpdate update) {
            g.updateEmoticons(update);
            
            // Other stuff
            if (refreshRequests.contains("emoticons")) {
                g.printLine("Emoticons list updated.");
                refreshRequests.remove("emoticons");
            }
        }
        
        @Override
        public void tokenVerified(String token, TokenInfo tokenInfo) {
            g.tokenVerified(token, tokenInfo);
        }
        
        @Override
        public void tokenRevoked(String error) {
            // TODO
        }
        
        @Override
        public void runCommercialResult(String stream, String text, RequestResultCode result) {
            commercialResult(stream, text, result);
        }
        
        @Override
        public void receivedChannelInfo(String stream, ChannelInfo info, RequestResultCode result) {
            
        }
        
        @Override
        public void receivedChannelStatus(ChannelStatus status, RequestResultCode resultCode) {
            g.channelStatusReceived(status, resultCode);
        }
    
        @Override
        public void putChannelInfoResult(RequestResultCode result, String error) {
            g.putChannelInfoResult(result, error);
        }

        @Override
        public void accessDenied() {
            api.checkToken();
        }

        @Override
        public void receivedUsericons(List<Usericon> icons) {
            usericonManager.addDefaultIcons(icons);
            g.updateModButtons(null);
            if (refreshRequests.contains("badges2")) {
                g.printLine("Badges2 updated.");
                refreshRequests.remove("badges2");
            }
            if (refreshRequests.contains("badges")) {
                g.printLine("Badges updated.");
                refreshRequests.remove("badges");
            }
        }

        @Override
        public void receivedFollowers(FollowerInfo followerInfo) {
            g.setFollowerInfo(followerInfo);
            followerInfoNames(followerInfo);
            receivedFollowerOrSubscriberCount(followerInfo);
        }
        
        /**
         * Set follower/subscriber count in StreamInfo and send to Stream Status
         * Writer.
         * 
         * @param followerInfo 
         */
        private void receivedFollowerOrSubscriberCount(FollowerInfo followerInfo) {
            if (followerInfo.requestError) {
                return;
            }
            StreamInfo streamInfo = api.getCachedStreamInfo(followerInfo.stream);
            if (streamInfo != null) {
                boolean changed = false;
                if (followerInfo.type == Follower.Type.SUBSCRIBER) {
                    changed = streamInfo.setSubscriberCount(followerInfo.total);
                }
                else if (followerInfo.type == Follower.Type.FOLLOWER) {
                    changed = streamInfo.setFollowerCount(followerInfo.total);
                }
                if (changed && streamInfo.isValid()) {
                    streamStatusWriter.streamStatus(streamInfo);
                }
            }
        }

        @Override
        public void newFollowers(FollowerInfo followerInfo) {
            g.newFollowers(followerInfo);
        }

        @Override
        public void receivedSubscribers(FollowerInfo info) {
            g.setSubscriberInfo(info);
            followerInfoNames(info);
            receivedFollowerOrSubscriberCount(info);
        }

        private void followerInfoNames(FollowerInfo info) {
            
        }
        
        @Override
        public void receivedFollower(String stream, String username, RequestResultCode result, Follower follower) {
            g.setFollowInfo(stream, username, result, follower);
        }

        @Override
        public void receivedDisplayName(String name, String displayName) {
            
        }

        @Override
        public void receivedServer(String channel, String server) {
            LOGGER.info("Received server info: "+channel+"/"+server);
            if (fixServer && server != null) {
                String s = Helper.getServer(server);
                int p = Helper.getPort(server);
                c.disconnect();
                prepareConnectionAnyChannel(s, String.valueOf(p));
            }
            else {
                //g.printLine(channel, "An error occured requesting server info.");
            }
        }

        @Override
        public void followResult(String message) {
            g.printSystem(message);
        }

        @Override
        public void autoModResult(TwitchApi.AutoModAction action, String msgId, TwitchApi.AutoModActionResult result) {
            g.autoModRequestResult(action, msgId, result);
            autoModCommandHelper.requestResult(action, msgId, result);
        }

        @Override
        public void receivedCheerEmoticons(Set<CheerEmoticon> emoticons) {
            if (refreshRequests.contains("bits")) {
                g.printLine("Bits received.");
                refreshRequests.remove("bits");
            }
            g.setCheerEmotes(emoticons);
        }

        @Override
        public void errorMessage(String error) {
            g.printLine(error);
        }
        
    }
    
    private void addTwitchApiResultListeners() {
        api.subscribe(ResultManager.Type.SHIELD_MODE_RESULT, (ResultManager.ShieldModeResult) (stream, enabled) -> {
            String channel = Helper.toChannel(stream);
            getChannelState(channel).setShieldMode(enabled);
        });
        api.subscribe(ResultManager.Type.PINNED_MESSAGE, (ResultManager.PinnedMessageResult) (stream, msg) -> {
            String channel = Helper.toChannel(stream);
            getChannelState(channel).setPinnedMessage(msg);
            g.channelStateUpdated(getChannelState(channel));
        });
    }

    private class MyRoomUpdatedListener implements RoomManager.RoomUpdatedListener {

        @Override
        public void roomUpdated(Room room) {
            if (c != null) {
                c.updateRoom(room);
            }
            if (g != null) {
                g.updateRoom(room);
            }
        }
        
    }
    
    // Webserver
    
    public void startWebserver() {
        if (webserver == null) {
            webserverState = new BigInteger(130, new SecureRandom()).toString(32);
            webserver = new Webserver(new WebserverListener(), webserverState);
            new Thread(webserver).start();
        }
        else {
            LOGGER.warning("Webserver already running");
            // When webserver is already running, it should be started
            g.webserverStarted();
        }
    }

    /**
     * The OAuth "state" value the currently running webserver instance
     * expects a token request to carry back, so it can be embedded in the
     * auth URL to verify the token actually came from the auth flow Chatty
     * itself initiated.
     *
     * @return The state value, or null if the webserver isn't running
     */
    public String getWebserverState() {
        return webserverState;
    }
    
    public void stopWebserver() {
        if (webserver != null) {
            webserver.stop();
        }
        else {
            LOGGER.info("No webserver running, can't stop it");
        }
    }
    
    private class WebserverListener implements Webserver.WebserverListener {

        @Override
        public void webserverStarted() {
            g.webserverStarted();
        }

        @Override
        public void webserverStopped() {
            webserver = null;
        }

        @Override
        public void webserverError(String error) {
            g.webserverError(error);
            webserver = null;
        }

        @Override
        public void webserverTokenReceived(String token) {
            g.webserverTokenReceived(token);
        }
    }

    /**
     * Get the channel logo URL for channels that are being joined.
     * 
     * @param joiningChannels
     */
    public void updateStreamChatLogos(Collection<String> joiningChannels) {
        List<String> logins = new ArrayList<>();
        for (String channel : joiningChannels) {
            if (Helper.isRegularChannel(channel)) {
                logins.add(Helper.toStream(channel));
            }
        }
        api.getCachedUserInfo(logins, (result) -> {
            for (Map.Entry<String, UserInfo> entry : result.entrySet()) {
                UserInfo info = entry.getValue();
                if (info != null && !StringUtil.isNullOrEmpty(info.profileImageUrl())) {
                    usericonManager.addChannelLogoUrl(Helper.toChannel(info.login()), info.profileImageUrl());
                }
            }
        });
    }
    
    public void resolveSourceData(User user, MsgTags tags, Consumer<MsgTags> resultListener) {
        if (!tags.isSharedMessage()) {
            resultListener.accept(tags);
        }
        else {
            String sourceRoomId = tags.get("source-room-id");
            api.getCachedUserInfoById(Collections.singletonList(sourceRoomId), requestResult -> {
                UserInfo info = requestResult.get(sourceRoomId);
                if (info != null) {
                    if (!StringUtil.isNullOrEmpty(info.profileImageUrl())) {
                        usericonManager.addChannelLogoUrl(Helper.toChannel(info.login()), info.profileImageUrl());
                    }
                    resultListener.accept(MsgTags.addTag(tags, MsgTags.SHARED_MESSAGE_SOURCE_CHANNEL, Helper.toChannel(info.login())));
                }
                else {
                    /**
                     * In case of error just output message, in which case
                     * channel icon and name will be missing, but there will
                     * still be some indication that it's a shared message.
                     */
                    resultListener.accept(tags);
                }
            });
        }
    }

    private class MyStreamInfoListener implements StreamInfoListener {
        
        private final ConcurrentMap<StreamInfo, Object> notFoundInfoDone
                = new ConcurrentHashMap<>();
        
        /**
         * The StreamInfo has been updated with new data from the API.
         * 
         * This may still hold a lock from the StreamInfoManager.
         * 
         * @param info 
         */
        @Override
        public void streamInfoUpdated(StreamInfo info) {
            g.updateState(true);
            g.updateChannelInfo(info);
            g.updateStreamLive(info);
            g.addStreamInfo(info);
            String channel = "#"+info.getStream();
            if (isChannelOpen(channel)) {
                // Log viewerstats if channel is still open and thus a log
                // is being written
                chatLog.viewerstats(channel, info.getViewerStats(false));
                if (info.getOnline() && info.isValid()) {
                    chatLog.viewercount(channel, info.getViewers());
                }
                printStreamLiveChange(info, channel);
            }
            streamStatusWriter.streamStatus(info);
            if (info.isNotFound() && notFoundInfoDone.putIfAbsent(info, info) == null) {
                g.printLine("** This channel doesn't seem to exist on Twitch. "
                        + "You may not be able to join this channel, but trying"
                        + " anyways. **");
            }
        }

        /**
         * Print a line when the stream changed between online and offline.
         *
         * @param info The updated StreamInfo
         * @param channel The channel to print to, must be open
         */
        private void printStreamLiveChange(StreamInfo info, String channel) {
            if (!info.isValidEnough()) {
                /**
                 * Stale data must not be reported as the stream going offline.
                 * The tab indicator can treat it as offline because it shows
                 * state, but a line claiming the stream just ended would be
                 * wrong.
                 */
                return;
            }
            /**
             * Track before reading the setting, so toggling the setting can't
             * produce a transition on the next update that never happened.
             */
            Transition transition = streamLiveTracker.update(info.getStream(), info.getOnline());
            if (transition != Transition.NONE && settings.getBoolean("printStreamLive")) {
                g.printLineByOwnerChannel(channel, "** "+info.getDisplayName()
                        +" is now "+(transition == Transition.WENT_LIVE ? "LIVE" : "OFFLINE")+" **");
            }
        }

        /**
         * Displays the new stream status. Prints to the channel of the stream,
         * which should usually be open because only current channels get stream
         * data requested, but check if its still open (request response is
         * delayed and it could have been closed in the meantime).
         * 
         * This may still hold a lock from the StreamInfoManager.
         *
         * @param info
         * @param newStatus
         */
        @Override
        public void streamInfoStatusChanged(StreamInfo info, String newStatus) {
            String channel = "#" + info.getStream();
            if (isChannelOpen(channel)) {
                if (settings.getBoolean("printStreamStatus")) {
                    g.printLineByOwnerChannel(channel, "~" + newStatus + "~");
                }
                g.setChannelNewStatus(channel, newStatus);
            }
            g.statusNotification(channel, info);
        }
    }
    
    /**
     * Log viewerstats for any open channels, which can be used to log any
     * remaining data on all channels when the program is closed.
     */
    private void logAllViewerstats() {
        for (String channel : c.getOpenChannels()) {
            logViewerstats(channel);
        }
    }
    
    /**
     * Gets the viewerstats for the given channel and logs them. This can be
     * used to log any remaining data when a channel is closed or the program is
     * exited.
     *
     * @param channel
     */
    private void logViewerstats(String channel) {
        if (Helper.isRegularChannelStrict(channel)) {
            ViewerStats stats = api.getStreamInfo(Helper.toStream(channel), null).getViewerStats(true);
            chatLog.viewerstats(channel, stats);
        }
    }

    /**
     * For testing. This requires Chatty.DEBUG and Chatty.HOTKEY to be enabled.
     * 
     * If enabled, AltGr+T can be used to trigger this method.
    */
    public void testHotkey() {
//        g.printMessage("", testUser, "abc 1", false);
        //Helper.unhandledException();
        //g.showTokenWarning();
        //g.showTestNotification();
        //logViewerstats("test");
        g.showTokenWarning();
        //g.testHotkey();
    }
    
    /**
     * Tries to run a commercial on the given stream with the given length.
     * 
     * Outputs a message about it in the appropriate channel.
     * 
     * @param stream The stream to run the commercial in
     * @param length The length of the commercial in seconds
     */
    public void runCommercial(String stream, int length) {
        String channel = Helper.toChannel(stream);
        if (stream == null || stream.isEmpty()) {
            commercialResult(stream, "Can't run commercial, not on a channel.", TwitchApi.RequestResultCode.FAILED);
        }
        else if (stream.equals(settings.getString("username"))) {
            // Broadcaster can use API
            if (isChannelOpen(channel)) {
                g.printLine(roomManager.getRoom(channel), Language.getString("chat.twitchcommands.commercial", length));
            }
            else {
                g.printLine(Language.getString("chat.twitchcommands.commercial", length)+" (" + stream + ")");
            }
            api.runCommercial(stream, length);
        }
        else {
            // Editor must use command
            if (isChannelOpen(channel)) {
                // Call this directly instead so the command added to "commands" is not called
                c.command(channel, "commercial", String.valueOf(length), null);
            }
            else {
                commercialResult(stream, "Can't run commercial, not in the channel.", TwitchApi.RequestResultCode.FAILED);
            }
        }
    }
    
    /**
     * Work with the result on trying to run a commercial, which mostly is
     * returned by the Twitch API, but may also be immediately called if
     * something is formally wrong (like no or empty stream name specified).
     * 
     * Outputs an info text about the result to the appropriate channel and
     * tells the GUI so a message can be displayed in the admin dialog.
     * 
     * @param stream
     * @param text
     * @param result 
     */
    private void commercialResult(String stream, String text, RequestResultCode result) {
        String channel = "#"+stream;
        if (isChannelOpen(channel)) {
            g.printLine(roomManager.getRoom(channel), text);
        } else {
            g.printLine(text+" ("+stream+")");
        }
        g.commercialResult(stream, text, result);
    }
    
    /**
     * Receive FrankerFaceZ emoticons and icons.
     */
    private class EmoticonsListener implements FrankerFaceZListener {

        @Override
        public void channelEmoticonsReceived(EmoticonUpdate emotes) {
            g.updateEmoticons(emotes);
            if (refreshRequests.contains("ffz")) {
                g.printLine("FFZ emotes updated.");
                refreshRequests.remove("ffz");
            }
            if (refreshRequests.contains("ffzglobal")) {
                g.printLine("Global FFZ emotes updated.");
                refreshRequests.remove("ffzglobal");
            }
        }

        @Override
        public void usericonsReceived(List<Usericon> icons) {
            usericonManager.addDefaultIcons(icons);
        }

        @Override
        public void botNamesReceived(String stream, Set<String> botNames) {
            if (settings.getBoolean("botNamesFFZ")) {
                String channel = Helper.toValidChannel(stream);
                botNameManager.addBotNames(channel, botNames);
            }
        }

        @Override
        public void wsInfo(String info) {
            g.printDebugFFZ(info);
        }

        @Override
        public void authorizeUser(String code) {
            c.sendSpamProtectedMessage("#frankerfacezauthorizer", "AUTH "+code, false);
        }

        @Override
        public void wsUserInfo(String info) {
            g.printSystem("FFZ: "+info);
        }
    }
    
    /**
     * Requests the third-party emotes for the channel, if enabled.
     * 
     * @param channel The name of the channel (can be stream or channel)
     */
    public void requestChannelEmotes(String channel) {
        if (settings.getBoolean("ffz")) {
            frankerFaceZ.requestEmotes(channel, false);
            frankerFaceZ.autoUpdateFeatureFridayEmotes();
        }
        if (settings.getBoolean("bttvEmotes")) {
            bttvEmotes.requestEmotes(channel, false);
        }
        if (settings.getBoolean("seventv")) {
            sevenTV.requestEmotes(channel, false);
            sevenTV.requestEmotes(null, false);
        }
//        api.getEmotesByStreams(Helper.toStream(channel)); // Removed
    }

    /**
     * Requests the chat history
     *
     * @param stream The name of the channel
     */
    public void requestChannelHistory(String stream) {
        boolean useHistoryService = historyManager.isEnabled() && !historyManager.isChannelExcluded(stream);
        boolean hasValidGap = isOutageBackfillDue(stream);

        if (!useHistoryService && !hasValidGap) {
            return;
        }

        String channelName = Helper.toChannel(stream);
        Room room = Room.createRegular(channelName);
        long gapEnd = c.getLastDowntimeGapEndMs();
        long gapStart = gapEnd - c.getLastDowntimeDurationMs();
        long finalGapStart = Math.max(gapStart, historyManager.getLatestMessageSeen(stream));
        long finalGapEnd = gapEnd;

        if (useHistoryService) {
            // Get the actual list of messages asynchronously. Also the
            // sole source of history-service coverage for outage backfill
            // below -- requesting it a second time here would duplicate
            // every message this call already prints to the GUI.
            g.printSystem(room, "### Pulling information from history service. ###");
            historyManager.getHistoricChatMessages(room, history -> {
                List<OutageMessage> fromHistoryService = new ArrayList<>();
                for (HistoryMessage currentMsg : history) {
                    User user = c.getUser(channelName, currentMsg.userName);
                    UserTagsUtil.updateUserFromHistory(user, currentMsg.tags);
                    g.printMessage(user, currentMsg.message, currentMsg.action, currentMsg.tags);

                    if (hasValidGap) {
                        long ts = currentMsg.tags.isHistoricMsg() ? currentMsg.tags.getHistoricTimeStamp() : -1;
                        if (ts >= finalGapStart && ts <= finalGapEnd) {
                            fromHistoryService.add(new OutageMessage("PRIVMSG", currentMsg.userName,
                                    currentMsg.message, currentMsg.action, currentMsg.tags, ts));
                        }
                    }
                }
                g.printSystem(room, "### Finished with history logs. ###");
                historyManager.setMessageSeen(stream);

                // Output messages that arrived live while loading the history
                for (QueuedMessage msg : historyManager.getQueuedMessages(stream)) {
                    g.printMessage(msg.user(), msg.text(), msg.action(), msg.tags());
                }

                if (hasValidGap) {
                    fetchMirrorAndRenderOutageBackfill(stream, channelName, room,
                            fromHistoryService, finalGapStart, finalGapEnd);
                }
            });
        } else {
            // History service is globally disabled, but outage backfill
            // still wants its coverage for this specific gap. Safe to
            // request directly since the catch-up above didn't run and
            // won't render anything to duplicate against.
            historyManager.getMessagesForRange(stream, finalGapStart, finalGapEnd, history -> {
                List<OutageMessage> fromHistoryService = new ArrayList<>();
                for (HistoryMessage hm : history) {
                    long ts = hm.tags.getLong("tmi-sent-ts", -1);
                    if (ts < 0 && hm.tags.isHistoricMsg()) {
                        ts = hm.tags.getHistoricTimeStamp();
                    }
                    if (ts >= finalGapStart && ts <= finalGapEnd) {
                        fromHistoryService.add(new OutageMessage("PRIVMSG", hm.userName, hm.message, hm.action, hm.tags, ts));
                    }
                }
                fetchMirrorAndRenderOutageBackfill(stream, channelName, room,
                        fromHistoryService, finalGapStart, finalGapEnd);
            });
        }
    }

    /**
     * Whether this channel just reconnected after real, not-yet-backfilled
     * downtime that outage backfill is configured to act on. Marks the
     * current downtime generation as handled as a side effect, so this is
     * safe to call at most once per join.
     */
    private boolean isOutageBackfillDue(String stream) {
        if (!outageBackfillManager.isEnabled()) {
            return false;
        }
        if (historyManager.isChannelExcluded(stream)) {
            return false;
        }
        long downtimeMs = c.getLastDowntimeDurationMs();
        if (downtimeMs < outageBackfillManager.getMinDowntimeMs()) {
            return false;
        }
        long generation = c.getDowntimeGeneration();
        Long previouslyDone = outageBackfillGenerationByChannel.get(stream);
        if (previouslyDone != null && previouslyDone == generation) {
            // Already backfilled for this reconnect (e.g. a manual
            // part/rejoin of this channel since, with no new outage)
            return false;
        }
        long gapEnd = c.getLastDowntimeGapEndMs();
        // Don't re-request messages already logged live (the uptime
        // tracker's on-disk mark can lag the true reconnect time by up to
        // its flush interval)
        long gapStart = Math.max(gapEnd - downtimeMs, historyManager.getLatestMessageSeen(stream));
        if (gapStart >= gapEnd) {
            return false;
        }
        outageBackfillGenerationByChannel.put(stream, generation);
        return true;
    }

    /**
     * Fetches the mirror source and merges it with whatever the history
     * service already found for the gap, then renders the combined,
     * deduped result.
     */
    private void fetchMirrorAndRenderOutageBackfill(String stream, String channelName, Room room,
            List<OutageMessage> fromHistoryService, long gapStart, long gapEnd) {
        outageBackfillManager.getMirrorMessages(stream, gapStart, gapEnd, mirrorMessages -> {
            List<OutageMessage> combined = new ArrayList<>(fromHistoryService);
            combined.addAll(mirrorMessages);
            printOutageBackfill(stream, channelName, room, combined, gapStart, gapEnd);
        });
    }

    private void printOutageBackfill(String stream, String channelName, Room room,
            List<OutageMessage> messages, long gapStart, long gapEnd) {
        if (messages.isEmpty()) {
            historyManager.setMessageSeen(stream, gapEnd);
            return;
        }
        List<OutageMessage> deduped = dedupOutageMessages(messages);
        deduped.sort(Comparator.comparingLong(m -> m.timestampMs));

        String markerBase = String.format("Recovered %d message%s via outage backfill "
                + "(third-party source, not received from Twitch; gap %s to %s)",
                deduped.size(), deduped.size() == 1 ? "" : "s",
                DateTime.formatFullDatetime(gapStart), DateTime.formatFullDatetime(gapEnd));
        g.printSystem(room, "### " + markerBase + ". ###");
        chatLog.outageBackfillMarker(channelName, "--- " + markerBase + " ---");

        for (OutageMessage m : deduped) {
            User user = c.getUser(channelName, m.userName);
            UserTagsUtil.updateUserFromHistory(user, m.tags);
            MsgTags historicTags = MsgTags.merge(m.tags,
                    MsgTags.create("historic-timestamp", String.valueOf(m.timestampMs)));

            if (m.command.equals("PRIVMSG")) {
                g.printMessage(user, m.message, m.action, historicTags);
                chatLog.outageBackfillMessage(channelName, user, m.message, m.action, m.timestampMs);
                int bits = m.tags.getBits();
                if (bits > 0) {
                    chatLog.outageBackfillBits(channelName, user, bits, m.timestampMs);
                }
            } else if (m.command.equals("USERNOTICE")) {
                String login = m.tags.get("login");
                String initialText = TwitchConnection.makeInitialUsernoticeText(m.tags, login);
                if (initialText == null) {
                    continue;
                }
                UsernoticeInfo info = TwitchConnection.makeUsernoticeInfo(user, m.tags, initialText, m.message);
                if (info == null) {
                    continue;
                }
                String attachedMessage = info.dropAttachedMessage() ? null : m.message;
                g.printUsernotice(info.type(), user, info.text(), attachedMessage, historicTags);
                String fullText = UserNotice.makeFullText(info.type(), info.text(), attachedMessage, historicTags);
                chatLog.outageBackfillInfo(channelName, fullText, m.timestampMs);
            }
        }
        chatLog.outageBackfillMarker(channelName, "--- End recovered block ---");
        g.printSystem(room, "### Outage backfill finished. ###");
        historyManager.setMessageSeen(stream, gapEnd);
    }

    /**
     * Removes duplicate messages across outage backfill sources, keyed by
     * Twitch's per-message id tag where present (exact, source-independent
     * identity), falling back to a user+time+text composite for the rare
     * message that lacks one.
     */
    private List<OutageMessage> dedupOutageMessages(List<OutageMessage> messages) {
        List<OutageMessage> result = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();
        Set<String> seenComposite = new HashSet<>();
        for (OutageMessage m : messages) {
            String id = m.tags.getId();
            if (id != null && !id.isEmpty()) {
                if (!seenIds.add(id)) {
                    continue;
                }
            } else {
                String composite = m.userName + "|" + m.timestampMs + "|" + m.message;
                if (!seenComposite.add(composite)) {
                    continue;
                }
            }
            result.add(m);
        }
        return result;
    }

    private class EmoteListener implements EmoticonListener {

        @Override
        public void receivedEmoticons(EmoticonUpdate emoticons) {
            g.updateEmoticons(emoticons);
            if (refreshRequests.contains("bttvemotes")) {
                g.printLine("BTTV emotes updated.");
                refreshRequests.remove("bttvemotes");
            }
            else if (refreshRequests.contains("seventv")) {
                g.printLine("7TV emotes updated.");
                refreshRequests.remove("seventv");
            }
        }

        @Override
        public void receivedBotNames(String stream, Set<String> names) {
            if (settings.getBoolean("botNamesBTTV")) {
                String channel = Helper.toValidChannel(stream);
                botNameManager.addBotNames(channel, names);
            }
        }
        
    }
    
    /**
     * Only used for testing. You have to restart Chatty for the spam protection
     * in the connectin to change.
     * 
     * @param value 
     */
    public void setLinesPerSeconds(String value) {
        spamProtection.setLinesPerSeconds(value);
        c.setSpamProtection(value);
    }
    
    /**
     * Exit the program. Do some cleanup first and save stuff to file (settings,
     * addressbook, chatlogs).
     * 
     * Should run in EDT.
     */
    public void exit() {
        shuttingDown = true;
        saveSettings(true, false);
        TextToSpeech.shutdownIfNecessary();
        logAllViewerstats();
        Pronouns.instance().saveCache();
        c.disconnect();
        frankerFaceZ.disconnectWs();
        eventSub.disconnect();
        pointsFeed.disconnect();
        g.cleanUp();
        chatLog.close();
        System.exit(0);
    }
    
    /**
     * Save all settings to file.
     * 
     * @param onExit If true, this will save the settings only if they haven't
     * already been saved with this being true before
     */
    public List<FileManager.SaveResult> saveSettings(boolean onExit, boolean force) {
        if (onExit) {
            if (settingsAlreadySavedOnExit) {
                return null;
            }
            settingsAlreadySavedOnExit = true;
        }
        
        // Prepare saving settings
        if (g != null && g.guiCreated) {
            // Run in EDT just to be safe
            GuiUtil.edtAndWait(g::saveWindowStates, "Save Window States");
        }
        // Actually write settings to file
        if (force || !settings.getBoolean("dontSaveSettings")) {
            LOGGER.info("Saving settings..");
            System.out.println("Saving settings..");
            return settings.saveSettingsToJson(force);
        }
        else {
            LOGGER.info("Not saving settings (disabled)");
        }
        return null;
    }
    
    public List<FileManager.SaveResult> manualBackup() {
        return settingsManager.fileManager.manualBackup();
    }
    
    private class SettingSaveListener implements SettingsListener {

        @Override
        public void aboutToSaveSettings(Settings settings) {
            GuiUtil.edtAndWait(() ->
                    settings.setString("previousChannel", Helper.buildStreamsString(g.getOpenChannels())),
                    "Save previous channels");
            EmoticonSizeCache.saveToFile();
        }
    }
    
    /**
     * Run the given check after a short delay. If another check for the same
     * stream is queued before then, only the latest one is run.
     *
     * @param owner Checks are only merged with others from the same owner
     * @param stream The stream the check is for
     * @param check What to run, not run in the EDT
     */
    static void queueEventSubCheck(Object owner, String stream, Runnable check) {
        BatchAction.queue(List.of(owner, stream), 100, false, true, check);
    }

    private class Messages implements TwitchConnection.ConnectionListener {
        
        private void checkEventSubListen(User user) {
            // Is user the local user (can be on any channel though)
            if (!user.getName().equals(c.getUsername())
                    || user.getStream() == null) {
                return;
            }
            
            Debugging.println("es", "Check %s (mod: %s)", user.getChannel(), user.hasChannelModeratorRights());
            
            // Mainly for listen/unlisten message held
            queueEventSubCheck(eventSub, user.getStream(), () -> checkEventSubListenInternal(user));
        }
        
        private void checkEventSubListenInternal(User user) {
            eventSub.setLocalUsername(c.getUsername());
            eventSub.listenRaid(user.getStream());
            if (AccessChecker.isBroadcaster(user, TokenInfo.Scope.MANAGE_POLLS)) {
                eventSub.listenPoll(user.getStream());
            }
            if (AccessChecker.isModerator(user, TokenInfo.Scope.MANAGE_SHIELD)) {
                eventSub.listenShield(user.getStream());
                api.getShieldMode(user.getRoom(), true);
            }
            if (AccessChecker.isModerator(user, TokenInfo.Scope.MANAGE_SHOUTOUTS)) {
                eventSub.listenShoutouts(user.getStream());
            }
            if (AccessChecker.isModerator("modActions", user,
                                          TokenInfo.Scope.BLOCKED_READ,
                                          TokenInfo.Scope.MANAGE_CHAT,
                                          TokenInfo.Scope.MANAGE_UNBAN_REQUESTS,
                                          TokenInfo.Scope.MANAGE_BANS,
                                          TokenInfo.Scope.MANAGE_MSGS,
                                          TokenInfo.Scope.MANAGE_WARNINGS,
                                          TokenInfo.Scope.READ_MODS,
                                          TokenInfo.Scope.READ_VIPS)) {
                eventSub.listenModActions(user.getStream());
            }
            if (AccessChecker.isModerator(user, TokenInfo.Scope.AUTOMOD)) {
                eventSub.listenAutoMod(user.getStream());
            }
            if (AccessChecker.isModerator(user, TokenInfo.Scope.READ_SUSPICIOUS_USERS)) {
                eventSub.listenSuspiciousMessage(user.getStream());
            }
            if (AccessChecker.isModerator(user, TokenInfo.Scope.MANAGE_WARNINGS)) {
                eventSub.listenWarnings(user.getStream());
            }
            
            if (!user.hasChannelModeratorRights()) {
                if (AccessChecker.hasScope(TokenInfo.Scope.USER_READ_CHAT)) {
                    eventSub.listenMessageHeld(user.getStream());
                }
            }
            else {
                eventSub.unlistenMessageHeld(user.getStream());
            }
            
            pointsFeed.listen(user.getStream(), PointsFeed.Topic.ADS);
            if (AccessChecker.isBroadcaster(user, TokenInfo.Scope.READ_POINTS)) {
                eventSub.listenPoints(user.getStream());
                // Would show every redemption twice
                pointsFeed.unlisten(user.getStream(), PointsFeed.Topic.REDEEMS);
            }
            else {
                pointsFeed.listen(user.getStream(), PointsFeed.Topic.REDEEMS);
            }
        }
        
        @Override
        public void onChannelJoined(User user) {
            channelFavorites.addJoined(user.getRoom());
            
            g.printLine(user.getRoom(), Language.getString("chat.joined", user.getRoom()));
            if (user.getRoom().hasTopic()) {
                g.printLine(user.getRoom(), user.getRoom().getTopicText());
            }
            
            // Icons and FFZ/BTTV Emotes
            //api.requestChatIcons(Helper.toStream(channel), false);
            api.getGlobalBadges(false);
            String stream = user.getStream();
            if (Helper.isValidStream(stream)) {
                api.getRoomBadges(stream, false);
                api.getCheers(stream, false);
                api.getEmotesByChannelId(stream, null, false);
                requestChannelEmotes(stream);
                frankerFaceZ.joined(stream);
                requestChannelHistory(stream);
                api.removeShieldModeCache(user.getRoom());
                checkEventSubListen(user);
                updateStreamInfoChannelOpen(user.getChannel());
            }
        }

        @Override
        public void onChannelLeft(Room room, boolean closeChannel) {
            chatLog.info(room.getFilename(), "You have left "+room.getDisplayName(), null);
            if (closeChannel) {
                closeChannel(room.getChannel());
            }
            else {
                g.printLine(room, Language.getString("chat.left", room));
            }
        }

        @Override
        public void onJoin(User user) {
            if (settings.getBoolean("showJoinsParts") && showUserInGui(user)) {
                g.printCompact("JOIN", user);
            }
            g.userJoined(user);
            chatLog.compact(user.getRoom().getFilename(), "JOIN", user.getRegularDisplayNick());
        }

        @Override
        public void onPart(User user) {
            if (settings.getBoolean("showJoinsParts") && showUserInGui(user)) {
                g.printCompact("PART", user);
            }
            chatLog.compact(user.getRoom().getFilename(), "PART", user.getRegularDisplayNick());
            g.userLeft(user);
        }

        @Override
        public void onUserUpdated(User user) {
            if (showUserInGui(user)) {
                g.updateUser(user);
            }
            g.updateUserinfo(user);
            checkEventSubListen(user);
        }

        @Override
        public void onChannelMessage(User user, String text, boolean action, MsgTags tags) {
            if (tags.isCustomReward()) {
                String rewardInfo = (String)settings.mapGet("rewards", tags.getCustomRewardId());
                String info = String.format("%s redeemed a custom reward (%s)",
                                            user.getDisplayNick(),
                                            rewardInfo != null ? rewardInfo : "unknown");
                g.printPointsNotice(user, info, text, tags, null, false, null);
            }
            else {
                if (!historyManager.addQueueMessage(user, text, tags, action)) {
                    if (!isOwnUsername(user.getName())
                            || !sendMessageManager.shouldIgnoreMessage(user, text, tags, action)) {
                        g.printMessage(user, text, action, tags);
                    }
                }
                if (tags.isReply() && tags.hasReplyUserMsg() && tags.hasId()) {
                    /**
                     * When using the API to send messages a message will be
                     * received back, so add the reply here instead of when
                     * sending the message (it's fine if there is some delay for
                     * this).
                     */
                    ReplyManager.addReply(tags.getReplyParentMsgId(), tags.getReplyThreadParentMsgId(), tags.getId(), String.format("<%s> %s", user.getName(), text), tags.getReplyUserMsg());
                }
                if (!action) {
                    addressbookCommands(user.getChannel(), user, text);
                    modCommandAddStreamHighlight(user, text, tags);
                }
                historyManager.setMessageSeen(user.getStream());
            }
        }

        @Override
        public void onNotice(String message) {
            g.printLine("[Notice] "+message);
        }

        @Override
        public void onInfo(Room room, String infoMessage, MsgTags tags) {
            if (tags != null) {
                if (tags.isValue("msg-id", "commercial_success"))  {
                    g.commercialResult(room.getStream(), StringUtil.shortenTo(infoMessage, 60), RequestResultCode.SUCCESS);
                }
                else if (tags.isValue("msg-id", "bad_commercial_error")) {
                    g.commercialResult(room.getStream(), StringUtil.shortenTo(infoMessage, 60), RequestResultCode.UNKNOWN);
                }
                // Some error responses, like no access, don't appear to have
                // commercial-specific ids, so they are not forwarded
            }
            g.printInfo(room, infoMessage, tags);
        }

        @Override
        public void onInfo(String message) {
            g.printLine(message);
        }
        
        @Override
        public void onJoinScheduled(Collection<String> channels) {
            for (String channel : channels) {
                g.joinScheduled(channel);
            }
            updateStreamChatLogos(channels);
            // Try to request stream info for all, so it doesn't do it one by one
            api.getStreamInfo(null, new HashSet<>(Helper.toStream(channels)));
        }

        @Override
        public void onJoinAttempt(Room room) {
            /**
             * This should be the event where the channel is first opened, and
             * the stream info should be output then. If the stream info is
             * already valid, then it is output now, otherwise it is requested
             * by this and output once it is received. Doing this later, like
             * onJoin, won't work because opening the channel will always
             * request stream info, so it might be output twice (once onJoin, a
             * second time because it is new).
             */
            if (!isChannelOpen(room.getChannel())) {
                g.printStreamInfo(room);
            }
            g.printLine(room, Language.getString("chat.joining", room));
        }

        @Override
        public void onUserAdded(User user) {
            if (showUserInGui(user)) {
                g.addUser(user);
            }
        }
        
        private boolean showUserInGui(User user) {
            if (!settings.getBoolean("ignoredUsersHideInGUI")) {
                return true;
            }
            return !settings.listContains("ignoredUsers", user.getName());
        }

        @Override
        public void onUserRemoved(User user) {
            g.removeUser(user);
        }

        @Override
        public void onBan(User user, long duration, String reason, String targetMsgId) {
            User localUser = c.getLocalUser(user.getChannel());
            if (localUser != user && !localUser.hasModeratorRights()) {
                // Remove reason if not the affected user and not a mod, to be
                // consistent with other applications
                reason = "";
            }
            g.userBanned(user, duration, reason, targetMsgId);
            UserInfo userInfo = api.getCachedOnlyUserInfo(user.getName());
            chatLog.userBanned(user.getRoom().getFilename(), user.getRegularDisplayNick(),
                    duration, reason, userInfo);
        }
        
        @Override
        public void onMsgDeleted(User user, String targetMsgId, String msg) {
            User localUser = c.getLocalUser(user.getChannel());
            if (localUser == user) {
                g.printLine(user.getRoom(), "Your message was deleted: "+msg);
            }
            g.msgDeleted(user, targetMsgId, msg);
            chatLog.msgDeleted(user, msg);
        }
        
        private Object connectAttemptMsgId;
        
        @Override
        public void onConnectionPrepare(String server) {
            g.updateState(true);
            connectAttemptMsgId = g.printLineAll(Language.getString("chat.connecting2"));
            g.printLineAllAppend(server + "..", connectAttemptMsgId);
        }
        
        @Override
        public void onConnectAttempt(String server, int port, boolean secured) {
            if (server != null) {
                if (connectAttemptMsgId != null) {
                    String text = String.format("%s:%d..%s",
                            server,
                            port,
                            secured ? " (" + Language.getString("chat.secured") + ")" : "");
                    g.printLineAllAppend(text, connectAttemptMsgId);
                    connectAttemptMsgId = null;
                }
            } else {
                g.printLineAll("Failed to connect (server or port invalid)");
            }
        }
        
        @Override
        public void onRegistered() {
            g.updateHighlightSetUsername(c.getUsername());
            g.updateUnlockedEmotes();
            //pubsub.listenModLog(c.getUsername(), settings.getString("token"));
        }

        @Override
        public void onMod(User user) {
            boolean modMessagesEnabled = settings.getBoolean("showModMessages");
            if (modMessagesEnabled && showUserInGui(user)) {
                g.printCompact("MOD", user);
            }
            chatLog.compact(user.getRoom().getFilename(), "MOD", user.getRegularDisplayNick());
        }

        @Override
        public void onUnmod(User user) {
            boolean modMessagesEnabled = settings.getBoolean("showModMessages");
            if (modMessagesEnabled && showUserInGui(user)) {
                g.printCompact("UNMOD", user);
            }
            chatLog.compact(user.getRoom().getFilename(), "UNMOD", user.getRegularDisplayNick());
        }

        @Override
        public void onDisconnect(int reason, String reasonMessage) {
            //g.clearUsers();
            if (reason == Irc.ERROR_REGISTRATION_FAILED) {
                api.checkToken();
            }
            if (reason == Irc.ERROR_CONNECTION_CLOSED) {
//                pubsub.checkConnection();
            }
        }

        @Override
        public void onConnectionStateChanged(int state) {
            g.updateState(true);
        }
        
        @Override
        public void onEmotesets(String channel, Set<String> emotesets) {
            emotesetManager.setIrcEmotesets(channel, emotesets);
        }

        @Override
        public void onConnectError(String message) {
            g.printLine(message);
        }

        @Override
        public void onJoinError(Set<String> toJoin, String errorChannel, TwitchConnection.JoinError error) {
            if (error == TwitchConnection.JoinError.NOT_REGISTERED) {
                String validChannels = Helper.buildStreamsString(toJoin);
                if (c.isOffline()) {
                    prepareConnectionWithChannel(validChannels);
                }
                else {
                    g.printLine(Language.getString("chat.joinError.notConnected", validChannels));
                }
            } else if (error == TwitchConnection.JoinError.ALREADY_JOINED) {
                if (toJoin.size() == 1) {
                    g.switchToChannel(errorChannel);
                } else {
                    g.printLine(Language.getString("chat.joinError.alreadyJoined", errorChannel));
                }
            } else if (error == TwitchConnection.JoinError.INVALID_NAME) {
                g.printLine(Language.getString("chat.joinError.invalid", errorChannel));
            } else if (error == TwitchConnection.JoinError.ROOM) {
                g.printLine(Language.getString("chat.joinError.rooms", errorChannel));
            }
        }

        @Override
        public void onRawReceived(String text) {
            ircLogger.onRawReceived(text);
        }

        @Override
        public void onRawSent(String text) {
            ircLogger.onRawSent(text);
        }

        @Override
        public void onGlobalInfo(String message) {
            g.printLineAll(message);
        }

        @Override
        public void onUserlistCleared(String channel) {
            g.clearUsers(channel);
        }
        
        @Override
        public void onChannelCleared(Room room) {
            if (room != null) {
                if (settings.getBoolean("clearChatOnChannelCleared")) {
                    g.clearChat(room);
                }
                g.printLine(room, "Channel was cleared by a moderator.");
            } else {
                g.printLine("One of the channels you joined was cleared by a moderator.");
            }
        }

        @Override
        public void onWhisper(User user, String message, String emotes) {
            w.whisperReceived(user, message, emotes);
        }

        @Override
        public void onSubscriberNotification(User user, String text, String message, int months, MsgTags tags) {
            g.printSubscriberMessage(user, text, message, tags);
            
            // May be using dummy User if from twitchnotify that doesn't contain a propery name tag
            if (user.getName().isEmpty()) {
                return;
            }
            String name = user.getName();
            if (!settings.getString("abSubMonthsChan").equalsIgnoreCase(user.getChannel())) {
                return;
            }
            List<Long> monthsDef = new ArrayList<>();
            settings.getList("abSubMonths", monthsDef);
            long max = 0;
            for (long entry : monthsDef) {
                if (months >= entry && entry > max) {
                    max = entry;
                }
            }
            if (name != null && max > 0) {
                String cat = max+"months";
                addressbook.add(name, cat);
                LOGGER.info(String.format("[Subscriber] Added '%s' with category '%s'",
                        name, cat));
            }
        }
        
        @Override
        public void onUsernotice(String type, User user, String text, String message, MsgTags tags) {
            g.printUsernotice(type, user, text, message, tags);
        }

        @Override
        public void onSpecialMessage(String name, String message) {
            g.printLine(roomManager.getRoom(name), message);
        }

        @Override
        public void onRoomId(String channel, String id) {
            if (Helper.isRegularChannel(channel)) {
                api.setUserId(Helper.toStream(channel), id);
            }
        }
        
    }
    
    private class IrcLogger {
        
        private final Logger IRC_LOGGER = Logger.getLogger(TwitchClient.IrcLogger.class.getName());
        
        IrcLogger() {
            IRC_LOGGER.setUseParentHandlers(false);
            FileHandler handler = Logging.getIrcFileHandler();
            if (handler != null) {
                IRC_LOGGER.addHandler(handler);
            }
        }
        
        public void onRawReceived(String text) {
            if (settings.getBoolean("debugLogIrc")) {
                g.printDebugIrc("--> " + text);
            }
            if (settings.getBoolean("debugLogIrcFile")) {
                IRC_LOGGER.info("--> " + text);
            }
        }
        
        public void onRawSent(String text) {
            if (settings.getBoolean("debugLogIrc")) {
                g.printDebugIrc("<-- " + text);
            }
            if (settings.getBoolean("debugLogIrcFile")) {
                IRC_LOGGER.info("<-- " + text);
            }
        }
        
    }
    
    public ChannelState getChannelState(String channel) {
        return c.getChannelState(channel);
    }
    
    /**
     * @param channel The channel (with leading #)
     * @return How long the local user has to wait between messages in slow
     * mode, 0 if slow mode is off or the user is exempt (moderator rights or
     * VIP)
     */
    public int getOwnSlowModeSeconds(String channel) {
        ChannelState state = getChannelState(channel);
        User localUser = getLocalUser(channel);
        if (state == null || localUser == null
                || localUser.hasModeratorRights() || localUser.isVip()) {
            return 0;
        }
        return Math.max(state.slowMode(), 0);
    }
    
    public Collection<String> getOpenChannels() {
        return c.getOpenChannels();
    }
    
    public Collection<Room> getOpenRooms() {
        return c.getOpenRooms();
    }
    
    /**
     * Get the currently open rooms, with a User object of the same username
     * attached to each room, if it already exists.
     *
     * @param user
     * @return A new List containing UserRoom objects of currently open rooms
     */
    public List<UserRoom> getOpenUserRooms(User user) {
        List<UserRoom> result = new ArrayList<>();
        Collection<Room> rooms = getOpenRooms();
        for (Room room : rooms) {
            User roomUser = c.getExistingUser(room.getChannel(), user.getName());
            result.add(new UserRoom(room, roomUser));
        }
        return result;
    }
    
    private class ChannelStateUpdater implements ChannelStateListener {

        @Override
        public void channelStateUpdated(ChannelState state) {
            g.updateState(true);
            g.channelStateUpdated(state);
        }

    }
    
    public String getSecondaryConnectionsStatus() {
        return String.format("%s%s",
                frankerFaceZ.isWsConnected() ? "F" : "",
                eventSub.isConnected() ? "M" : "");
    }
    
    private class MyWhisperListener implements WhisperListener {

        @Override
        public void whisperReceived(User user, String message, String emotes) {
            g.printMessage(user, message, false, MsgTags.create("emotes", emotes));
            g.updateUser(user);
        }

        @Override
        public void info(String message) {
            g.printLine(message);
        }

        @Override
        public void whisperSent(User to, String message) {
            g.printMessage(to, message, true);
        }
    }
    
}

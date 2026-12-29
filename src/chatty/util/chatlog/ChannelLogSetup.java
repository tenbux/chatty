package chatty.util.chatlog;

import chatty.util.settings.Settings;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.Set;

/**
 * How the settings affect reading channel logs.
 */
public class ChannelLogSetup {

    private static final Set<String> SUPPORTED_TIMESTAMPS = Set.of("[yyyy-MM-dd HH:mm:ss]", "[yyyy-MM-dd HH:mm:ssXXX]");

    private ChannelLogSetup() {
    }

    /**
     * Finds out why the chat messages of a channel can't be read from its log.
     *
     * @param settings the log settings
     * @param isChannelLogged whether logging is on for the channel
     * @return the reason to show to the user, or null if they can be read
     */
    public static String findUnsupportedReason(Settings settings, boolean isChannelLogged) {
        if (!isChannelLogged || !settings.getBoolean("logMessage")) {
            return "Logging is off for this channel";
        }
        boolean isDefaultTemplate = settings.getString("logMessageTemplate")
                .equals(settings.getStringDefault("logMessageTemplate"));
        boolean isSupportedTimestamp = SUPPORTED_TIMESTAMPS.contains(settings.getString("logTimestamp"));
        if (!isDefaultTemplate || !isSupportedTimestamp) {
            return "Log format not supported (custom timestamp or message template)";
        }
        return null;
    }

    /**
     * Creates a reader for the log files of a channel.
     *
     * @param settings the log settings
     * @param logDir the base log directory, can be null
     * @param channelName the channel as used in the log file names
     * @param zone zone of the dates in the log file names
     * @return the reader, or null if there is no log directory
     */
    public static ChannelLogReader createReader(Settings settings, Path logDir, String channelName, ZoneId zone) {
        if (logDir == null) {
            return null;
        }
        Path dir = settings.getBoolean("logSubdirectories") ? logDir.resolve(channelName) : logDir;
        return new ChannelLogReader(dir, channelName, settings.getString("logSplit"), zone);
    }
}

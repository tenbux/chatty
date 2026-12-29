
package chatty.gui.components.userinfo;

import chatty.User;
import chatty.util.MiscUtil;
import chatty.util.RepeatMsgHelper;
import chatty.util.StringUtil;
import chatty.util.Timestamp;
import chatty.util.chatlog.UserLogHistory;
import chatty.util.colors.ColorCorrectionNew;
import chatty.util.settings.Settings;

import javax.swing.*;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultHighlighter;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 *
 * @author tduva
 */
public class PastMessages extends JTextArea {
    
    private Timestamp timestampFormat = new Timestamp("[HH:mm:ss]", "");

    private final RepeatMsgHelper repeatHelper;
    private final Settings settings;
    
    private final Map<Integer, Integer> highlights = new HashMap<>();
    private int highlightStart;
    private final DefaultHighlighter.DefaultHighlightPainter highlightPainter;
    
    // These values are used in the settings, so they must not be changed
    public final static int CURRENT_MSG = 1;
    public final static int REPEATED_MSG = 1 << 1;
    public final static int MOD_ACTION = 1 << 2;
    public final static int AUTO_MOD = 1 << 3;
    public final static int LOW_TRUST = 1 << 4;
    
    public PastMessages(RepeatMsgHelper repeat, Settings settings) {
        setEditable(false);
        setLineWrap(true);
        setWrapStyleWord(true);
        this.repeatHelper = repeat;
        this.settings = settings;
        highlightPainter = new DefaultHighlighter.DefaultHighlightPainter(ColorCorrectionNew.offset(getBackground(), 0.8f));
    }
    
    /**
     * Shows the messages of the user.
     * 
     * @param user The user, or null to show nothing
     * @param currentMessageId The id of the message to mark, can be null
     * @param logged Messages from the chat log, to show the ones from before
     * the messages the user has
     */
    public void update(User user, String currentMessageId, List<User.TextMessage> logged) {
        setText(null);
        if (user != null) {
            highlights.clear();
            setText(makeLines(user, currentMessageId, logged));

            for (Map.Entry<Integer, Integer> entry : highlights.entrySet()) {
                try {
                    getHighlighter().addHighlight(entry.getKey(), entry.getValue(), highlightPainter);
                }
                catch (BadLocationException ex) {
                    // Ignore
                }
            }
        }
    }

    private void startHighlight(int highlightMask, int pos, int type) {
        if (MiscUtil.isBitEnabled(highlightMask, type)) {
            highlightStart = pos;
        }
    }

    private void endHighlight(int highlightMask, int pos, int type) {
        if (MiscUtil.isBitEnabled(highlightMask, type)
                && pos > highlightStart) {
            highlights.put(highlightStart, pos);
        }
    }

    private String makeLines(User user, String currentMessageId, List<User.TextMessage> logged) {
        // Looked up once per rebuild rather than on every highlight segment
        // (there can be several per message across a whole scrollback).
        int highlightMask = (int) settings.getLong("userMessagesHighlight");
        StringBuilder b = new StringBuilder();
        if (user.linesCleared()) {
            b.append("<some lines cleared due to user inactivity>\n");
        }
        if (user.maxLinesExceeded()) {
            b.append("<only last ");
            b.append(user.getMaxNumberOfLines());
            b.append(" lines are saved>\n");
        }
        String currentMsgText = user.getMessageText(currentMessageId);
        String lowTrustInfo = null;
        int messageCountSinceLowTrustInfo = 0;
        List<User.Message> messages = UserLogHistory.merge(logged, user.getMessages(), user.getMaxNumberOfLines());
        int currentDay = 0;
        for (User.Message m : messages) {
            messageCountSinceLowTrustInfo++;
            // Date separator
            LocalDateTime date = LocalDateTime.ofInstant(Instant.ofEpochMilli(m.getTime()), ZoneId.systemDefault());
            if (date.getDayOfMonth() != currentDay) {
                currentDay = date.getDayOfMonth();
                b.append("- ");
                b.append(date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)));
                b.append(" -");
                b.append("\n");
            }
            // Messages
            switch (m) {
                case User.TextMessage tm -> {

                    if (tm.lowTrust != null) {
                        if (lowTrustInfo == null
                                || !lowTrustInfo.equals(tm.lowTrust.makeInfo())
                                || messageCountSinceLowTrustInfo > 4) {
                            lowTrustInfo = tm.lowTrust.makeInfo();
                            b.append(timestampFormat.make(m.getTime(), user.getRoom())).append("I ");
                            startHighlight(highlightMask, b.length(), LOW_TRUST);
                            b.append(lowTrustInfo);
                            endHighlight(highlightMask, b.length(), LOW_TRUST);
                            b.append("\n");
                            messageCountSinceLowTrustInfo = 0;
                        }
                    }

                    int simPercentage = 0;
                    if (!StringUtil.isNullOrEmpty(currentMessageId)
                            && currentMessageId.equals(tm.id)) {
                        startHighlight(highlightMask, b.length(), CURRENT_MSG);
                        b.append(">");
                        endHighlight(highlightMask, b.length(), CURRENT_MSG);
                    } else if (currentMsgText != null) {
                        simPercentage = repeatHelper.getPercentage(user, tm.text, currentMsgText);
                    }
                    b.append(timestampFormat.make(m.getTime(), user.getRoom()));
                    if (tm.lowTrust != null) {
                        startHighlight(highlightMask, b.length(), LOW_TRUST);
                        switch (tm.lowTrust.treatment) {
                            case ACTIVE_MONITORING:
                                b.append("[M]");
                                break;
                            case RESTRICTED:
                                b.append("[R]");
                                break;
                        }
                        endHighlight(highlightMask, b.length(), LOW_TRUST);
                    }
                    if (simPercentage > 0) {
                        startHighlight(highlightMask, b.length() + 1, REPEATED_MSG);
                        b.append(" [").append(simPercentage).append("%]");
                        endHighlight(highlightMask, b.length(), REPEATED_MSG);
                    }
                    addSourceChannel(tm, b);
                    if (tm.action) {
                        b.append("* ");
                    } else {
                        b.append(" ");
                    }
                    b.append(tm.text);
                    b.append("\n");
                }
                case User.BanMessage bm -> {
                    b.append(timestampFormat.make(m.getTime(), user.getRoom()));
                    addSourceChannel(m, b);
                    b.append(">");

                    startHighlight(highlightMask, b.length(), MOD_ACTION);
                    if (bm.duration > 0) {
                        b.append("Timed out (").append(bm.duration).append("s)");
                    } else {
                        b.append("Banned permanently");
                    }
                    endHighlight(highlightMask, b.length(), MOD_ACTION);
                    if (bm.id != null) {
                        b.append(" (single message)");
                    }
                    if (bm.reason != null && !bm.reason.isEmpty()) {
                        b.append(" [").append(bm.reason).append("]");
                    }
                    if (bm.by != null) {
                        b.append(" (@").append(bm.by).append(")");
                    }
                    b.append("\n");
                }
                case User.UnbanMessage ubm -> {
                    b.append(timestampFormat.make(m.getTime(), user.getRoom()));
                    addSourceChannel(m, b);
                    b.append(">");

                    startHighlight(highlightMask, b.length(), MOD_ACTION);
                    if (ubm.type == User.UnbanMessage.TYPE_UNBAN) {
                        b.append("Unbanned");
                    } else if (ubm.type == User.UnbanMessage.TYPE_UNTIMEOUT) {
                        b.append("Timeout removed");
                    }
                    endHighlight(highlightMask, b.length(), MOD_ACTION);
                    b.append(" (@").append(ubm.by).append(")");
                    b.append("\n");
                }
                case User.MsgDeleted md -> {
                    b.append(timestampFormat.make(m.getTime(), user.getRoom()));
                    addSourceChannel(m, b);
                    b.append(">");

                    startHighlight(highlightMask, b.length(), MOD_ACTION);
                    b.append("Message deleted:");
                    endHighlight(highlightMask, b.length(), MOD_ACTION);
                    b.append(" ").append(md.msg);
                    if (md.by != null) {
                        b.append(" (@").append(md.by).append(")");
                    }
                    b.append("\n");
                }
                case User.SubMessage sm -> {

                    int simPercentage = 0;
                    if (!StringUtil.isNullOrEmpty(currentMessageId)
                            && currentMessageId.equals(sm.id)) {
                        startHighlight(highlightMask, b.length(), CURRENT_MSG);
                        b.append(">");
                        endHighlight(highlightMask, b.length(), CURRENT_MSG);
                    } else if (currentMsgText != null) {
                        simPercentage = repeatHelper.getPercentage(user, sm.attached_message, currentMsgText);
                    }

                    b.append(timestampFormat.make(m.getTime(), user.getRoom()));

                    if (simPercentage > 0) {
                        startHighlight(highlightMask, b.length() + 1, REPEATED_MSG);
                        b.append(" [").append(simPercentage).append("%]");
                        endHighlight(highlightMask, b.length(), REPEATED_MSG);
                    }

                    addSourceChannel(sm, b);
                    b.append("$ ");
                    b.append(sm.system_msg);
                    if (!sm.attached_message.isEmpty()) {
                        b.append(" [").append(sm.attached_message).append("]");
                    }
                    b.append("\n");
                }
                case User.InfoMessage im -> {
                    b.append(timestampFormat.make(m.getTime(), user.getRoom()));
                    addSourceChannel(im, b);
                    b.append("I ");

                    b.append(im.full_text);
                    b.append("\n");
                }
                case User.WarnMessage wm -> {
                    b.append(timestampFormat.make(m.getTime(), user.getRoom())).append("! ");
                    if (wm.by == null && wm.reason == null) {
                        b.append("Warning acknowledged");
                    } else {
                        b.append("Warned by ").append(wm.by).append(" (").append(wm.reason).append(")");
                    }
                    b.append("\n");
                }
                case User.ModAction ma -> {
                    b.append(timestampFormat.make(m.getTime(), user.getRoom()));
                    addSourceChannel(m, b);
                    b.append(">");

                    b.append("ModAction: ");
                    b.append(ma.commandAndParameters);
                    b.append("\n");
                }
                case User.AutoModMessage ma -> {
                    if (!StringUtil.isNullOrEmpty(currentMessageId)
                            && currentMessageId.equals(ma.id)) {
                        b.append(">");
                    }
                    b.append(timestampFormat.make(m.getTime(), user.getRoom())).append(">");
                    startHighlight(highlightMask, b.length(), AUTO_MOD);
                    b.append("Filtered by AutoMod");
                    switch (ma.status) {
                        case AUTOMOD_APPROVED:
                            b.append(":APPROVED");
                            break;
                        case AUTOMOD_DENIED:
                            b.append(":DENIED");
                            break;
                        case AUTOMOD_EXPIRED:
                            b.append(":EXPIRED");
                            break;
                    }
                    endHighlight(highlightMask, b.length(), AUTO_MOD);
                    if (!StringUtil.isNullOrEmpty(ma.reason)) {
                        b.append(" [").append(ma.reason).append("]");
                    }
                    b.append(": ").append(ma.message);
                    if (ma.moderatorName != null) {
                        b.append(" (@").append(ma.moderatorName).append(")");
                    }
                    b.append("\n");
                }
                default -> {
                }
            }
        }
        // Remove last newline
        if (!b.isEmpty() && b.charAt(b.length() - 1) == '\n') {
            b.deleteCharAt(b.length() - 1);
        }
        return b.toString();
    }

    public void setTimestampFormat(Timestamp timestampFormat) {
        if (timestampFormat != null) {
            this.timestampFormat = timestampFormat;
        }
    }
    
    private void addSourceChannel(User.Message m, StringBuilder b) {
        if (m instanceof User.SharedMessage sm) {
            String channel = sm.getSourceChannel();
            b.append("[");
            b.append(channel != null ? channel : "?");
            b.append("]");
        }
    }
    
}

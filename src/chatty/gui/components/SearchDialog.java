
package chatty.gui.components;

import chatty.gui.GuiUtil;
import chatty.gui.MainGui;
import chatty.lang.Language;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionListener;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Dialog to search text in the chat.
 * 
 * @author tduva
 */
public class SearchDialog extends JDialog {
    
    private static final Color COLOR_NORMAL = new JLabel().getBackground();
    private static final Color COLOR_NO_RESULT = new Color(255,165,80);
    
    private static final int NO_RESULT_COLOR_TIME = 300;
    
    private final Timer timer;
    private final JTextField searchText = new JTextField(20);
    private final JCheckBox allChannels = new JCheckBox(Language.getString("searchDialog.allChannels"));
    //private final JCheckBox highlightAll = new JCheckBox("Highlight all occurences");
    
    private Channel chan;
    
    private static final Map<Window, SearchDialog> created = new HashMap<>();
    
    public static void showSearchDialog(Channel channel, MainGui g, Window owner) {
        SearchDialog dialog = created.get(owner);
        if (dialog == null) {
            dialog = new SearchDialog(g, owner);
            dialog.setLocationRelativeTo(owner);
            GuiUtil.installEscapeCloseOperation(dialog);
            created.put(owner, dialog);
        }
        dialog.setChannel(channel);
        dialog.setVisible(true);
        // I don't think this really changes anything, but just in case
        dialog.pack();
    }
    
    private SearchDialog(final MainGui g, final Window owner) {
        super(owner);
        setTitle(Language.getString("searchDialog.title"));
        setLayout(new GridBagLayout());
 
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = 0;
        gbc.gridy = 0;
        gbc.gridwidth = 1;
        gbc.insets = new Insets(5,5,5,5);
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.weightx = 1;
        gbc.anchor = GridBagConstraints.WEST;
        
        add(searchText, gbc);
        gbc.gridx = 1;
        gbc.weightx = 0;
        JButton searchButton = new JButton(Language.getString("searchDialog.button.search"));
        GuiUtil.smallButtonInsets(searchButton);
        searchButton.setFocusable(false);
        add(searchButton, gbc);
        gbc.gridx = 0;
        gbc.gridy = 1;
        gbc.gridwidth = 2;
        gbc.insets = new Insets(0, 5, 5, 5);
        allChannels.setFocusable(false);
        add(allChannels, gbc);

        timer = new Timer(NO_RESULT_COLOR_TIME, e -> searchText.setBackground(COLOR_NORMAL));
        timer.setRepeats(false);
        ActionListener listener = e -> {
            boolean found;
            if (allChannels.isSelected()) {
                Channel hit = g.searchAllChannels(chan, searchText.getText());
                found = hit != null;
                if (found) {
                    // Continue from where the match was found
                    chan = hit;
                }
            }
            else {
                found = g.search(chan, searchText.getText());
            }
            if (!found) {
                searchText.setBackground(COLOR_NO_RESULT);
                timer.restart();
            }
        };
        searchText.addActionListener(listener);
        searchButton.addActionListener(listener);

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                g.resetSearch(chan);
                searchText.setText(null);
                searchText.setBackground(COLOR_NORMAL);
            }
        });
        
        pack();
    }
    
    public void setChannel(Channel chan) {
        this.chan = chan;
    }

    /**
     * Search channels one after another, wrapping around, until a search
     * finds something. The start is searched again at the end, since a
     * search that ran out of matches starts over from the newest line.
     *
     * @param <T> The channel type
     * @param order All channels, in the order to search them
     * @param start The channel to search first, if it's not in
     * {@code order} all channels are searched once from the first
     * @param searchNext Finds the next match in a channel, returns false if
     * there are no more
     * @return The channel where a match was found, or null if none was found
     */
    public static <T> T searchAcross(List<T> order, T start, Predicate<T> searchNext) {
        int startIndex = order.indexOf(start);
        if (startIndex == -1) {
            for (T item : order) {
                if (searchNext.test(item)) {
                    return item;
                }
            }
            return null;
        }
        for (int i = 0; i <= order.size(); i++) {
            T item = order.get((startIndex + i) % order.size());
            if (searchNext.test(item)) {
                return item;
            }
        }
        return null;
    }
    
}

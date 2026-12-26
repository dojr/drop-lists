package com.droplists;

import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.function.Consumer;
import javax.inject.Inject;
import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.border.Border;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;
import net.runelite.client.util.SwingUtil;

/**
 * The side panel, showing either all lists or the editor of one list.
 */
class DropListsPanel extends PluginPanel
{
	private static final Color CHECK_COLOR = new Color(218, 165, 32);
	private static final Icon UNCHECKED_ICON = checkboxIcon(false);
	private static final Icon CHECKED_ICON = checkboxIcon(true);
	private static final Border PANEL_BORDER = new EmptyBorder(10, 10, 10, 10);
	private static final Border EMPTY_BORDER = BorderFactory.createEmptyBorder();
	private static final Insets ACTION_BUTTON_MARGIN = new Insets(2, 8, 2, 8);
	private static Font cachedLabelFont;
	private static Dimension cachedLabelSize;

	private final DropListManager dropListManager;
	private final ItemLookup itemLookup;
	private final LeftClickTracker leftClickTracker;
	private final ItemManager itemManager;

	private final JPanel contentPanel = new JPanel(new BorderLayout());
	private final JPanel status = new JPanel(new BorderLayout(6, 0));

	// The open editor, or null while all lists are shown
	private EditorView editor;
	private ListsView listsView;

	// The list open in the editor. Read on the client thread when a menu opens.
	private volatile String selectedListId;

	@Inject
	DropListsPanel(DropListManager dropListManager, ItemLookup itemLookup, LeftClickTracker leftClickTracker,
		ItemManager itemManager)
	{
		super(false);
		this.dropListManager = dropListManager;
		this.itemLookup = itemLookup;
		this.leftClickTracker = leftClickTracker;
		this.itemManager = itemManager;

		setLayout(new BorderLayout());
		setBackground(ColorScheme.DARK_GRAY_COLOR);
		setBorder(PANEL_BORDER);

		contentPanel.setBackground(ColorScheme.DARK_GRAY_COLOR);
		add(contentPanel, BorderLayout.CENTER);

		status.setOpaque(false);

		showLists();
	}

	String getSelectedListId()
	{
		return selectedListId;
	}

	boolean isOpen(EditorView view)
	{
		return editor == view;
	}

	/** Shows the lists of a newly loaded profile. */
	void reload()
	{
		if (listsView != null)
		{
			listsView.resetLeftClicks();
		}
		showLists();
	}

	@Override
	public void onDeactivate()
	{
		if (editor != null)
		{
			closeEditor();
		}
	}

	void createList()
	{
		openEditor(dropListManager.createList("New list").getId());
		editor.focusName();
	}

	void openEditor(String listId)
	{
		DropList list = dropListManager.findList(listId).orElseThrow();
		clearStatus();
		selectedListId = listId;
		editor = new EditorView(this, dropListManager, itemLookup, leftClickTracker, itemManager, list);
		show(editor);
		editor.focusSearch();
	}

	void closeEditor()
	{
		editor.saveName();
		showLists();
	}

	private void showLists()
	{
		clearStatus();
		editor = null;
		selectedListId = null;
		if (listsView == null)
		{
			listsView = new ListsView(this, dropListManager,
				new LeftClicksView(dropListManager, leftClickTracker, itemManager));
		}
		else
		{
			listsView.attachStatus();
			listsView.selectListsTab();
			listsView.refresh();
		}
		show(listsView);
	}

	private void show(JPanel view)
	{
		contentPanel.removeAll();
		contentPanel.add(view, BorderLayout.CENTER);
		contentPanel.revalidate();
		contentPanel.repaint();
	}

	/** Turns all lists off, or back on as they were. */
	void setPaused(boolean paused)
	{
		dropListManager.setPaused(paused);
		refreshPaused();
	}

	void refreshPaused()
	{
		dropListManager.publishLists();
		if (editor == null)
		{
			listsView.refresh();
			listsView.refreshLeftClicks();
		}
		else
		{
			editor.refreshToggle();
			editor.refreshOverrides();
		}
	}

	/** Must be called when the left-click of items may have changed other than through the lists. */
	void refreshLeftClicks()
	{
		if (editor == null)
		{
			listsView.refreshLeftClicks();
		}
		else
		{
			editor.refreshOverrides();
		}
	}

	/** Redraws the open editor rows when display settings such as value warning change. */
	void refreshEditorRows()
	{
		if (editor != null)
		{
			editor.refreshRows();
		}
	}

	/** The message shown in whichever view is open. */
	JComponent getStatus()
	{
		return status;
	}

	void clearStatus()
	{
		status.removeAll();
		status.setVisible(false);
	}

	void showError(String message)
	{
		showStatus(message, ColorScheme.PROGRESS_ERROR_COLOR, 135, null);
	}

	void showMessage(String message)
	{
		showStatus(message, ColorScheme.LIGHT_GRAY_COLOR, 135, null);
	}

	void showMessage(String message, String actionName, Runnable action)
	{
		JButton button = new JButton(actionName);
		button.setMargin(ACTION_BUTTON_MARGIN);
		button.addActionListener(e ->
		{
			clearStatus();
			action.run();
		});
		// Leave room for the button
		showStatus(message, ColorScheme.LIGHT_GRAY_COLOR, 90, button);
	}

	private void showStatus(String message, Color color, int width, JButton actionButton)
	{
		clearStatus();
		// The fixed width makes the label wrap instead of being cut off
		JLabel label = createSmallLabel("<html><body style='width: " + width + "px'>" + escape(message) + "</body></html>");
		label.setForeground(color);

		JButton dismissButton = new JButton("×");
		SwingUtil.removeButtonDecorations(dismissButton);
		dismissButton.setFont(FontManager.getRunescapeBoldFont());
		dismissButton.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		dismissButton.setPreferredSize(new Dimension(20, 20));
		dismissButton.setBorder(EMPTY_BORDER);
		// Keep the cursor in the search box
		dismissButton.setFocusable(false);
		dismissButton.setToolTipText("Dismiss");
		dismissButton.addActionListener(e -> clearStatus());

		// Keeps the buttons at their own height next to a message of several lines
		JPanel buttons = new JPanel(new GridBagLayout());
		buttons.setOpaque(false);
		if (actionButton != null)
		{
			buttons.add(actionButton);
		}
		buttons.add(dismissButton);

		status.add(label, BorderLayout.CENTER);
		status.add(buttons, BorderLayout.EAST);
		status.setVisible(true);
		status.revalidate();
	}

	/** Safe to call from any thread. */
	void addItem(String listId, int itemId)
	{
		SwingUtilities.invokeLater(() -> updateItems(listId, List.of(), List.of(itemId)));
	}

	/** Safe to call from any thread. */
	void removeItem(String listId, int itemId)
	{
		SwingUtilities.invokeLater(() -> updateItems(listId, List.of(itemId), List.of()));
	}

	void updateItems(String listId, List<Integer> removed, List<Integer> added)
	{
		dropListManager.updateItems(listId, removed, added);
		if (editor == null)
		{
			listsView.refresh();
			listsView.refreshLeftClicks();
		}
		else if (listId.equals(selectedListId))
		{
			editor.itemsUpdated(removed, added);
		}
	}

	static JCheckBox createCheckBox(boolean selected, String tooltip, Consumer<Boolean> onToggle)
	{
		JCheckBox checkBox = new JCheckBox();
		checkBox.setOpaque(false);
		checkBox.setIcon(UNCHECKED_ICON);
		checkBox.setSelectedIcon(CHECKED_ICON);
		checkBox.setSelected(selected);
		checkBox.setToolTipText(tooltip);
		checkBox.addActionListener(e -> onToggle.accept(checkBox.isSelected()));
		return checkBox;
	}

	static void styleField(JTextField field)
	{
		field.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		field.setForeground(Color.WHITE);
		field.setCaretColor(Color.WHITE);
	}

	static JTextField createSearchField(String placeholder, Runnable onChange)
	{
		JTextField field = new JTextField();
		styleField(field);
		field.putClientProperty("JTextField.placeholderText", placeholder);
		field.putClientProperty("JTextField.showClearButton", true);
		field.getDocument().addDocumentListener(new DocumentListener()
		{
			@Override
			public void insertUpdate(DocumentEvent e)
			{
				onChange.run();
			}

			@Override
			public void removeUpdate(DocumentEvent e)
			{
				onChange.run();
			}

			@Override
			public void changedUpdate(DocumentEvent e)
			{
			}
		});
		return field;
	}

	/** A label for text that can be long: it is cut off instead of widening the panel. */
	static JLabel createNameLabel(String name)
	{
		JLabel label = new JLabel();
		// Names are user input, show them as typed
		label.putClientProperty("html.disable", Boolean.TRUE);
		label.setText(name);
		label.setForeground(Color.WHITE);
		Font font = label.getFont();
		if (font != null)
		{
			if (font != cachedLabelFont || cachedLabelSize == null)
			{
				cachedLabelFont = font;
				cachedLabelSize = new Dimension(0, label.getFontMetrics(font).getHeight());
			}
			label.setPreferredSize(cachedLabelSize);
		}
		else
		{
			label.setPreferredSize(new Dimension(0, label.getPreferredSize().height));
		}
		return label;
	}

	static JLabel createSmallLabel(String text)
	{
		JLabel label = new JLabel(text);
		label.setFont(FontManager.getRunescapeSmallFont());
		label.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		return label;
	}

	static String escape(String text)
	{
		return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
	}

	private static Icon checkboxIcon(boolean checked)
	{
		int size = 14;
		BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = image.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

		g.setColor(ColorScheme.DARK_GRAY_COLOR);
		g.fillRoundRect(0, 0, size - 1, size - 1, 4, 4);
		g.setColor(ColorScheme.MEDIUM_GRAY_COLOR);
		g.drawRoundRect(0, 0, size - 1, size - 1, 4, 4);

		if (checked)
		{
			g.setColor(CHECK_COLOR);
			g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			g.drawPolyline(new int[]{3, 6, 11}, new int[]{7, 10, 3}, 3);
		}

		g.dispose();
		return new ImageIcon(image);
	}
}

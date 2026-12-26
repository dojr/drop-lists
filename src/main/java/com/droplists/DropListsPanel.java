package com.droplists;

import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.function.Consumer;
import javax.inject.Inject;
import javax.swing.Icon;
import javax.swing.ImageIcon;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;

/**
 * The side panel, showing either all lists or the editor of one list.
 */
class DropListsPanel extends PluginPanel
{
	private static final Color CHECK_COLOR = new Color(218, 165, 32);
	private static final Icon UNCHECKED_ICON = checkboxIcon(false);
	private static final Icon CHECKED_ICON = checkboxIcon(true);

	private final DropListManager dropListManager;
	private final ItemLookup itemLookup;
	private final ItemManager itemManager;

	private final JPanel contentPanel = new JPanel(new BorderLayout());
	private final JLabel statusLabel = new JLabel();

	// The open editor, or null while all lists are shown
	private EditorView editor;

	// The list open in the editor. Read on the client thread when a menu opens.
	private volatile String selectedListId;

	@Inject
	DropListsPanel(DropListManager dropListManager, ItemLookup itemLookup, ItemManager itemManager)
	{
		super(false);
		this.dropListManager = dropListManager;
		this.itemLookup = itemLookup;
		this.itemManager = itemManager;

		setLayout(new BorderLayout());
		setBackground(ColorScheme.DARK_GRAY_COLOR);
		setBorder(new EmptyBorder(10, 10, 10, 10));

		contentPanel.setBackground(ColorScheme.DARK_GRAY_COLOR);
		add(contentPanel, BorderLayout.CENTER);

		statusLabel.setFont(FontManager.getRunescapeSmallFont());
		statusLabel.setForeground(ColorScheme.PROGRESS_ERROR_COLOR);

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
		setStatus(null);
		selectedListId = listId;
		editor = new EditorView(this, dropListManager, itemLookup, itemManager, list);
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
		setStatus(null);
		editor = null;
		selectedListId = null;
		refreshLists();
	}

	void refreshLists()
	{
		show(new ListsView(this, dropListManager));
	}

	private void show(JPanel view)
	{
		contentPanel.removeAll();
		contentPanel.add(view, BorderLayout.CENTER);
		contentPanel.revalidate();
		contentPanel.repaint();
	}

	/** The message shown in whichever view is open. */
	JComponent getStatusComponent()
	{
		return statusLabel;
	}

	void setStatus(String message)
	{
		// The fixed width makes the label wrap instead of being cut off
		statusLabel.setText(message == null ? "" : "<html><body style='width: 150px'>" + escape(message) + "</body></html>");
		statusLabel.setVisible(message != null);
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
			refreshLists();
		}
		else if (listId.equals(selectedListId))
		{
			editor.loadItems();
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

	/** A label for text that can be long: it is cut off instead of widening the panel. */
	static JLabel createNameLabel(String name)
	{
		JLabel label = new JLabel();
		// Names are user input, show them as typed
		label.putClientProperty("html.disable", Boolean.TRUE);
		label.setText(name);
		label.setForeground(Color.WHITE);
		label.setPreferredSize(new Dimension(0, label.getPreferredSize().height));
		return label;
	}

	static JLabel createSmallLabel(String text)
	{
		JLabel label = new JLabel(text);
		label.setFont(FontManager.getRunescapeSmallFont());
		label.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		return label;
	}

	private static String escape(String text)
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

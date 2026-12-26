package com.droplists;

import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.gameval.InventoryID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.DynamicGridLayout;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;
import net.runelite.client.util.ImageUtil;
import net.runelite.client.util.LinkBrowser;
import net.runelite.client.util.SwingUtil;
import net.runelite.http.api.item.ItemPrice;

@Slf4j
class DropListsPanel extends PluginPanel
{
	private static final String GITHUB_URL = "https://github.com/dojr/drop-lists";
	private static final int MAX_REPORTED_NAMES = 5;
	private static final Color CHECK_COLOR = new Color(218, 165, 32);
	private static final Icon UNCHECKED_ICON = checkboxIcon(false);
	private static final Icon CHECKED_ICON = checkboxIcon(true);

	private final DropListManager dropListManager;
	private final ItemManager itemManager;
	private final ItemNames itemNames;
	private final Client client;
	private final ClientThread clientThread;

	// The list open in the editor, or null on the overview. Written on the EDT, and
	// read on the client thread when a menu opens.
	private volatile String selectedListId;

	// Items the editor text stands for, by id. Null until the names have been loaded,
	// while the text says nothing about the list and must not be saved.
	private Map<Integer, String> shownItems;

	// Editor text that is already saved or being saved
	private String syncedText;

	private final JPanel contentPanel = new JPanel(new BorderLayout());

	private final JTextField listNameField = new JTextField();
	private final JTextArea itemsArea = new JTextArea(8, 1);
	private final JLabel statusLabel = new JLabel();

	@Inject
	DropListsPanel(DropListManager dropListManager, ItemManager itemManager, ItemNames itemNames, Client client,
		ClientThread clientThread)
	{
		super(false);
		this.dropListManager = dropListManager;
		this.itemManager = itemManager;
		this.itemNames = itemNames;
		this.client = client;
		this.clientThread = clientThread;

		setLayout(new BorderLayout());
		setBackground(ColorScheme.DARK_GRAY_COLOR);
		setBorder(new EmptyBorder(10, 10, 10, 10));

		contentPanel.setBackground(ColorScheme.DARK_GRAY_COLOR);
		add(contentPanel, BorderLayout.CENTER);

		statusLabel.setFont(FontManager.getRunescapeSmallFont());
		statusLabel.setForeground(ColorScheme.PROGRESS_ERROR_COLOR);
		setStatus(null);

		rebuild();
	}

	String getSelectedListId()
	{
		return selectedListId;
	}

	void reload()
	{
		setStatus(null);
		rebuild();
	}

	@Override
	public void onDeactivate()
	{
		if (selectedListId != null)
		{
			closeEditor();
		}
	}

	private void rebuild()
	{
		DropList list = selectedListId == null ? null : dropListManager.findList(selectedListId).orElse(null);

		contentPanel.removeAll();
		if (list != null)
		{
			contentPanel.add(buildEditorView(list), BorderLayout.CENTER);
		}
		else
		{
			selectedListId = null;
			contentPanel.add(buildOverviewView(), BorderLayout.CENTER);
		}
		contentPanel.revalidate();
		contentPanel.repaint();
	}

	private JPanel buildOverviewView()
	{
		JPanel wrapper = new JPanel(new BorderLayout(0, 8));
		wrapper.setBackground(ColorScheme.DARK_GRAY_COLOR);

		JPanel header = new JPanel(new BorderLayout(0, 8));
		header.setBackground(ColorScheme.DARK_GRAY_COLOR);

		JLabel title = new JLabel("Drop Lists");
		title.setForeground(Color.WHITE);

		BufferedImage githubIcon = ImageUtil.loadImageResource(DropListsPanel.class, "github.png");
		JButton githubButton = new JButton(new ImageIcon(ImageUtil.alphaOffset(githubIcon, 0.6f)));
		githubButton.setRolloverIcon(new ImageIcon(githubIcon));
		SwingUtil.removeButtonDecorations(githubButton);
		githubButton.setBorder(BorderFactory.createEmptyBorder());
		githubButton.setToolTipText("Open Drop Lists on GitHub");
		githubButton.addActionListener(e -> LinkBrowser.browse(GITHUB_URL));

		JPanel titleRow = new JPanel(new BorderLayout());
		titleRow.setBackground(ColorScheme.DARK_GRAY_COLOR);
		titleRow.add(title, BorderLayout.CENTER);
		titleRow.add(githubButton, BorderLayout.EAST);

		JButton newListButton = new JButton("New list");
		newListButton.addActionListener(e ->
		{
			DropList list = dropListManager.createList("New list");
			openEditor(list.getId());

			// Select the placeholder name so that typing replaces it
			listNameField.selectAll();
			listNameField.requestFocusInWindow();
		});

		JButton importButton = new JButton("Import list");
		importButton.setToolTipText("Create a list from copied clipboard data");
		importButton.addActionListener(e -> importListFromClipboard());

		JPanel buttons = new JPanel(new GridLayout(1, 2, 4, 0));
		buttons.setBackground(ColorScheme.DARK_GRAY_COLOR);
		buttons.add(newListButton);
		buttons.add(importButton);

		header.add(titleRow, BorderLayout.NORTH);

		// BorderLayout leaves no gap while the status is hidden
		JPanel actions = new JPanel(new BorderLayout(0, 4));
		actions.setBackground(ColorScheme.DARK_GRAY_COLOR);
		actions.add(buttons, BorderLayout.CENTER);
		actions.add(statusLabel, BorderLayout.SOUTH);
		header.add(actions, BorderLayout.SOUTH);

		JPanel listsContainer = new JPanel(new DynamicGridLayout(0, 1, 0, 4));
		listsContainer.setBackground(ColorScheme.DARK_GRAY_COLOR);

		for (DropList list : dropListManager.getLists())
		{
			listsContainer.add(buildOverviewRow(list));
		}

		if (dropListManager.getLists().isEmpty())
		{
			JLabel empty = new JLabel("No lists yet. Create one to get started.");
			empty.setFont(FontManager.getRunescapeSmallFont());
			empty.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
			listsContainer.add(empty);
		}

		JPanel north = new JPanel(new BorderLayout());
		north.setBackground(ColorScheme.DARK_GRAY_COLOR);
		north.add(listsContainer, BorderLayout.NORTH);

		JScrollPane scrollPane = new JScrollPane(north);
		scrollPane.setBorder(BorderFactory.createEmptyBorder(4, 0, 0, 0));
		scrollPane.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);

		wrapper.add(header, BorderLayout.NORTH);
		wrapper.add(scrollPane, BorderLayout.CENTER);
		return wrapper;
	}

	private JPanel buildOverviewRow(DropList list)
	{
		JPanel row = new JPanel(new BorderLayout(6, 0));
		row.setBackground(ColorScheme.DARK_GRAY_COLOR);

		JLabel nameLabel = new JLabel();
		// Names are user input, show them as typed
		nameLabel.putClientProperty("html.disable", Boolean.TRUE);
		nameLabel.setText(list.getName());
		nameLabel.setFont(FontManager.getRunescapeBoldFont());
		nameLabel.setForeground(Color.WHITE);
		// Take the width that is left, so that a long name is cut off instead of widening the row
		nameLabel.setPreferredSize(new Dimension(0, nameLabel.getPreferredSize().height));

		int itemCount = list.getItemIds().size();
		JLabel countLabel = new JLabel(itemCount + (itemCount == 1 ? " item" : " items"));
		countLabel.setFont(FontManager.getRunescapeSmallFont());
		countLabel.setForeground(ColorScheme.LIGHT_GRAY_COLOR);

		JButton editButton = new JButton();
		editButton.setLayout(new BorderLayout(6, 0));
		editButton.add(nameLabel, BorderLayout.CENTER);
		editButton.add(countLabel, BorderLayout.EAST);
		editButton.setBackground(ColorScheme.DARK_GRAY_HOVER_COLOR);
		editButton.setFocusPainted(false);
		editButton.setContentAreaFilled(false);
		editButton.setOpaque(false);
		editButton.setBorder(BorderFactory.createCompoundBorder(
			BorderFactory.createLineBorder(ColorScheme.MEDIUM_GRAY_COLOR, 1),
			new EmptyBorder(4, 6, 4, 6)));
		editButton.setToolTipText("Edit this list's items");
		editButton.addActionListener(e -> openEditor(list.getId()));
		editButton.addMouseListener(new java.awt.event.MouseAdapter()
		{
			@Override
			public void mouseEntered(java.awt.event.MouseEvent e)
			{
				editButton.setContentAreaFilled(true);
			}

			@Override
			public void mouseExited(java.awt.event.MouseEvent e)
			{
				editButton.setContentAreaFilled(false);
			}
		});

		JCheckBox enabledBox = new JCheckBox();
		enabledBox.setBackground(ColorScheme.DARK_GRAY_COLOR);
		enabledBox.setOpaque(false);
		enabledBox.setIcon(UNCHECKED_ICON);
		enabledBox.setSelectedIcon(CHECKED_ICON);
		enabledBox.setSelected(list.isEnabled());
		enabledBox.setToolTipText("Toggle left-click drop on/off");
		enabledBox.addActionListener(e -> dropListManager.setListEnabled(list.getId(), enabledBox.isSelected()));

		JPopupMenu popupMenu = new JPopupMenu();
		JMenuItem copyItem = new JMenuItem("Copy list");
		copyItem.addActionListener(e -> copyListToClipboard(list.getId()));

		JMenuItem deleteItem = new JMenuItem("Delete list");
		deleteItem.addActionListener(e ->
		{
			dropListManager.deleteList(list.getId());
			rebuild();
		});
		popupMenu.add(copyItem);
		popupMenu.add(deleteItem);
		row.setComponentPopupMenu(popupMenu);
		editButton.setComponentPopupMenu(popupMenu);

		row.add(enabledBox, BorderLayout.WEST);
		row.add(editButton, BorderLayout.CENTER);
		return row;
	}

	private JPanel buildEditorView(DropList list)
	{
		JPanel wrapper = new JPanel(new BorderLayout(0, 8));
		wrapper.setBackground(ColorScheme.DARK_GRAY_COLOR);

		JPanel header = new JPanel(new BorderLayout(6, 0));
		header.setBackground(ColorScheme.DARK_GRAY_COLOR);

		JButton backButton = new JButton("<");
		backButton.setPreferredSize(new Dimension(32, 24));
		backButton.setToolTipText("Back to lists");
		backButton.addActionListener(e -> closeEditor());

		JCheckBox enabledBox = new JCheckBox();
		enabledBox.setBackground(ColorScheme.DARK_GRAY_COLOR);
		enabledBox.setOpaque(false);
		enabledBox.setIcon(UNCHECKED_ICON);
		enabledBox.setSelectedIcon(CHECKED_ICON);
		enabledBox.setSelected(list.isEnabled());
		enabledBox.setToolTipText("Toggle left-click drop on/off");
		enabledBox.addActionListener(e -> dropListManager.setListEnabled(list.getId(), enabledBox.isSelected()));

		JLabel toggleLabel = new JLabel("Toggle left-click drop on/off");
		toggleLabel.setFont(FontManager.getRunescapeSmallFont());
		toggleLabel.setForeground(ColorScheme.LIGHT_GRAY_COLOR);

		JPanel togglePanel = new JPanel(new BorderLayout(4, 0));
		togglePanel.setBackground(ColorScheme.DARK_GRAY_COLOR);
		togglePanel.add(toggleLabel, BorderLayout.WEST);
		togglePanel.add(enabledBox, BorderLayout.EAST);

		header.add(backButton, BorderLayout.WEST);
		header.add(togglePanel, BorderLayout.EAST);

		JPanel body = new JPanel(new DynamicGridLayout(0, 1, 0, 6));
		body.setBackground(ColorScheme.DARK_GRAY_COLOR);

		listNameField.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		listNameField.setForeground(Color.WHITE);
		listNameField.setCaretColor(Color.WHITE);
		listNameField.setText(list.getName());
		removeListeners(listNameField);
		listNameField.addActionListener(e -> saveListName());
		listNameField.addFocusListener(new NameFocusListener());

		itemsArea.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		itemsArea.setForeground(Color.WHITE);
		itemsArea.setCaretColor(Color.WHITE);
		itemsArea.setLineWrap(true);
		itemsArea.setWrapStyleWord(true);
		itemsArea.setBorder(new EmptyBorder(4, 6, 4, 6));
		removeFocusListeners(itemsArea);
		itemsArea.addFocusListener(new ItemsFocusListener());
		loadItems(list);

		JLabel nameLabel = new JLabel("List name");
		nameLabel.setFont(FontManager.getRunescapeSmallFont());
		nameLabel.setForeground(ColorScheme.LIGHT_GRAY_COLOR);

		JLabel itemsLabel = new JLabel("Items (comma separated)");
		itemsLabel.setFont(FontManager.getRunescapeSmallFont());
		itemsLabel.setForeground(ColorScheme.LIGHT_GRAY_COLOR);

		JLabel hint = new JLabel("<html>Type item names separated by commas.<br>Or right-click inventory items to append.</html>");
		hint.setFont(FontManager.getRunescapeSmallFont());
		hint.setForeground(ColorScheme.LIGHT_GRAY_COLOR);

		body.add(nameLabel);
		body.add(listNameField);
		body.add(itemsLabel);

		JScrollPane itemsScroll = new JScrollPane(itemsArea);
		itemsScroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
		itemsScroll.setPreferredSize(new Dimension(PANEL_WIDTH, 160));

		JPanel bottom = new JPanel(new BorderLayout(0, 6));
		bottom.setBackground(ColorScheme.DARK_GRAY_COLOR);
		bottom.add(statusLabel, BorderLayout.CENTER);
		bottom.add(hint, BorderLayout.SOUTH);

		JPanel center = new JPanel(new BorderLayout(0, 6));
		center.setBackground(ColorScheme.DARK_GRAY_COLOR);
		center.add(body, BorderLayout.NORTH);
		center.add(itemsScroll, BorderLayout.CENTER);
		center.add(bottom, BorderLayout.SOUTH);

		wrapper.add(header, BorderLayout.NORTH);
		wrapper.add(center, BorderLayout.CENTER);
		return wrapper;
	}

	private void openEditor(String listId)
	{
		selectedListId = listId;
		setStatus(null);
		rebuild();
	}

	private void closeEditor()
	{
		saveListName();
		saveItems();
		selectedListId = null;
		rebuild();
	}

	private void setStatus(String message)
	{
		// The fixed width makes the label wrap instead of being cut off
		statusLabel.setText(message == null ? "" : "<html><body style='width: 150px'>" + escape(message) + "</body></html>");
		statusLabel.setVisible(message != null);
	}

	private void copyListToClipboard(String listId)
	{
		String data = dropListManager.exportList(listId);
		if (data == null)
		{
			return;
		}

		Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(data), null);
	}

	private void importListFromClipboard()
	{
		String data;
		try
		{
			data = (String) Toolkit.getDefaultToolkit().getSystemClipboard().getData(DataFlavor.stringFlavor);
		}
		catch (UnsupportedFlavorException | IOException | IllegalStateException ex)
		{
			// IllegalStateException means another application is holding the clipboard
			log.debug("Failed to read clipboard for list import", ex);
			data = null;
		}

		importList(data);
	}

	void importList(String data)
	{
		DropList created = data == null ? null : dropListManager.importList(data.trim());
		if (created == null)
		{
			setStatus("The clipboard does not contain a drop list. Use \"Copy list\" on a list to share it.");
			return;
		}

		openEditor(created.getId());
	}

	private void saveListName()
	{
		if (selectedListId == null)
		{
			return;
		}

		String name = listNameField.getText().trim();
		if (name.isEmpty())
		{
			return;
		}

		dropListManager.renameList(selectedListId, name);
	}

	/**
	 * Applies the editor text to the open list. Names already in the list keep their ids,
	 * so only newly typed names are looked up.
	 */
	private void saveItems()
	{
		final String raw = itemsArea.getText();
		if (selectedListId == null || shownItems == null || raw.equals(syncedText))
		{
			return;
		}

		syncedText = raw;
		setStatus(null);

		final Set<String> names = parseNames(raw);
		final List<Integer> removed = new ArrayList<>();
		final Set<String> unknown = parseNames(raw);
		shownItems.forEach((itemId, name) ->
		{
			unknown.remove(name);
			if (!names.contains(name))
			{
				removed.add(itemId);
			}
		});
		shownItems.keySet().removeAll(removed);

		final String listId = selectedListId;
		dropListManager.updateItems(listId, removed, List.of());
		if (!unknown.isEmpty())
		{
			final Map<Integer, String> editedItems = shownItems;
			lookUpItems(unknown, found -> applyFoundItems(listId, raw, editedItems, unknown, found));
		}
	}

	/**
	 * Adds the items found for newly typed names. The user may have edited the text
	 * again, left the list or even reopened it since the lookup started.
	 */
	private void applyFoundItems(String listId, String raw, Map<Integer, String> editedItems,
		Set<String> unknown, Map<String, Map<Integer, String>> found)
	{
		boolean listOpen = listId.equals(selectedListId);
		boolean sameEdit = listOpen && shownItems == editedItems;
		if (sameEdit)
		{
			// Ignore names that were deleted again in the meantime
			Set<String> current = parseNames(itemsArea.getText());
			unknown.retainAll(current);
			found.keySet().retainAll(current);
		}

		Map<Integer, String> foundItems = new LinkedHashMap<>();
		found.values().forEach(foundItems::putAll);
		dropListManager.updateItems(listId, List.of(), foundItems.keySet());

		unknown.removeAll(found.keySet());
		if (!unknown.isEmpty())
		{
			String unmatched = unknown.stream().limit(MAX_REPORTED_NAMES).collect(Collectors.joining(", "));
			if (unknown.size() > MAX_REPORTED_NAMES)
			{
				unmatched += " and " + (unknown.size() - MAX_REPORTED_NAMES) + " more";
			}
			setStatus("Not added, no match for: " + unmatched
				+ ". Check the spelling, or right-click the item in your inventory.");
		}

		if (selectedListId == null)
		{
			// Refresh the item counts
			rebuild();
			return;
		}

		if (!listOpen || shownItems == null)
		{
			return;
		}

		if (!sameEdit)
		{
			foundItems.forEach(this::showItem);
			return;
		}

		shownItems.putAll(foundItems);
		if (!itemsArea.getText().equals(raw))
		{
			// Still being edited, leave the text alone until the next save
			return;
		}

		Set<String> displayNames = new LinkedHashSet<>();
		for (String name : splitNames(raw))
		{
			Map<Integer, String> items = found.get(name);
			displayNames.add(items != null ? items.values().iterator().next() : name);
		}
		itemsArea.setText(String.join(", ", displayNames));
		// Look unmatched names up again on the next save
		syncedText = unknown.isEmpty() ? itemsArea.getText() : null;
	}

	/**
	 * Finds the items for each name and passes them to the callback on the EDT, as typed
	 * name -> item id -> item name. Names without a match are left out.
	 */
	private void lookUpItems(Set<String> names, Consumer<Map<String, Map<Integer, String>>> callback)
	{
		// Look these up here so that the item list is never loaded on the client thread
		final Map<String, List<Integer>> listed = new HashMap<>();
		names.forEach(name -> listed.put(name, itemNames.find(name)));

		clientThread.invoke(() ->
		{
			final Map<String, Map<Integer, String>> found = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
			listed.forEach((name, itemIds) ->
			{
				Integer itemId = findHeldOrTradeableItem(name);
				if (itemId == null && itemIds.isEmpty())
				{
					itemId = findOnlyPartialMatch(name);
				}

				if (itemId != null)
				{
					addFoundItem(found, name, itemId);
				}
				else
				{
					itemIds.forEach(id -> addFoundItem(found, name, id));
				}
			});

			SwingUtilities.invokeLater(() -> callback.accept(found));
		});
	}

	private void addFoundItem(Map<String, Map<Integer, String>> found, String typedName, int itemId)
	{
		found.computeIfAbsent(typedName, n -> new LinkedHashMap<>()).put(itemId, dropListManager.getItemName(itemId));
	}

	private void loadItems(DropList list)
	{
		final String listId = list.getId();
		final List<Integer> itemIds = list.getItemIds();

		shownItems = null;
		syncedText = null;
		itemsArea.setText("");
		itemsArea.setEditable(false);

		clientThread.invoke(() ->
		{
			// Item definitions are not available while the client is still starting
			if (client.getGameState().ordinal() < GameState.LOGIN_SCREEN.ordinal())
			{
				return false;
			}

			final Map<Integer, String> items = new LinkedHashMap<>();
			for (int itemId : itemIds)
			{
				items.put(itemId, dropListManager.getItemName(itemId));
			}

			SwingUtilities.invokeLater(() ->
			{
				if (!listId.equals(selectedListId) || shownItems != null)
				{
					return;
				}

				DropList current = dropListManager.findList(listId).orElse(null);
				if (current == null)
				{
					return;
				}

				if (!current.getItemIds().equals(itemIds))
				{
					// An earlier save landed in the meantime
					loadItems(current);
					return;
				}

				shownItems = items;
				itemsArea.setText(String.join(", ", new LinkedHashSet<>(items.values())));
				syncedText = itemsArea.getText();
				itemsArea.setEditable(true);
				if (!listNameField.isFocusOwner())
				{
					itemsArea.requestFocusInWindow();
				}
			});
			return true;
		});
	}

	private static List<String> splitNames(String text)
	{
		List<String> names = new ArrayList<>();
		for (String token : text.split(","))
		{
			String name = token.trim();
			if (!name.isEmpty())
			{
				names.add(name);
			}
		}
		return names;
	}

	/** The distinct names in the text, ignoring case. */
	private static Set<String> parseNames(String text)
	{
		Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
		names.addAll(splitNames(text));
		return names;
	}

	private Integer findHeldOrTradeableItem(String query)
	{
		ItemContainer inventory = client.getItemContainer(InventoryID.INV);
		if (inventory != null)
		{
			for (Item item : inventory.getItems())
			{
				if (item.getId() <= 0)
				{
					continue;
				}

				int itemId = itemManager.canonicalize(item.getId());
				String name = itemManager.getItemComposition(itemId).getName();
				if (name != null && name.equalsIgnoreCase(query))
				{
					return itemId;
				}
			}
		}

		for (ItemPrice itemPrice : itemManager.search(query))
		{
			if (itemPrice.getName().equalsIgnoreCase(query))
			{
				return itemManager.canonicalize(itemPrice.getId());
			}
		}

		return null;
	}

	private Integer findOnlyPartialMatch(String query)
	{
		// search() returns every tradeable item whose name contains the query
		List<ItemPrice> matches = itemManager.search(query);
		return matches.size() == 1 ? itemManager.canonicalize(matches.get(0).getId()) : null;
	}

	/** Called on the client thread. */
	void removeItemFromInventory(int itemId)
	{
		SwingUtilities.invokeLater(() ->
		{
			if (selectedListId == null)
			{
				return;
			}

			dropListManager.updateItems(selectedListId, List.of(itemId), List.of());
			if (shownItems == null)
			{
				return;
			}

			String name = shownItems.remove(itemId);
			if (name != null && !shownItems.containsValue(name))
			{
				List<String> names = splitNames(itemsArea.getText());
				names.removeIf(name::equalsIgnoreCase);
				replaceItemsText(names);
			}
		});
	}

	/** Called on the client thread. */
	void addItemFromInventory(int itemId)
	{
		final String name = dropListManager.getItemName(itemId);

		SwingUtilities.invokeLater(() ->
		{
			if (selectedListId == null)
			{
				return;
			}

			dropListManager.updateItems(selectedListId, List.of(), List.of(itemId));
			if (shownItems != null)
			{
				showItem(itemId, name);
			}
		});
	}

	private void showItem(int itemId, String name)
	{
		shownItems.put(itemId, name);
		List<String> names = splitNames(itemsArea.getText());
		if (names.stream().noneMatch(name::equalsIgnoreCase))
		{
			names.add(name);
			replaceItemsText(names);
		}
	}

	private void replaceItemsText(List<String> names)
	{
		// Keep unsaved typing marked as unsaved
		boolean synced = itemsArea.getText().equals(syncedText);
		itemsArea.setText(String.join(", ", names));
		if (synced)
		{
			syncedText = itemsArea.getText();
		}
	}

	private static String escape(String text)
	{
		return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
	}

	private static void removeListeners(JTextField field)
	{
		for (java.awt.event.ActionListener al : field.getActionListeners())
		{
			field.removeActionListener(al);
		}
		removeFocusListeners(field);
	}

	private static void removeFocusListeners(java.awt.Component component)
	{
		for (java.awt.event.FocusListener fl : component.getFocusListeners())
		{
			if (fl instanceof NameFocusListener || fl instanceof ItemsFocusListener)
			{
				component.removeFocusListener(fl);
			}
		}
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

	private final class NameFocusListener extends java.awt.event.FocusAdapter
	{
		@Override
		public void focusLost(java.awt.event.FocusEvent e)
		{
			saveListName();
		}
	}

	private final class ItemsFocusListener extends java.awt.event.FocusAdapter
	{
		@Override
		public void focusLost(java.awt.event.FocusEvent e)
		{
			saveItems();
		}
	}
}

package com.droplists;

import java.awt.AWTEvent;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.EventQueue;
import java.awt.Insets;
import java.awt.Point;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.border.Border;
import javax.swing.border.LineBorder;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.DynamicGridLayout;
import net.runelite.client.ui.FontManager;
import net.runelite.client.util.QuantityFormatter;
import net.runelite.client.util.SwingUtil;

/**
 * Edits one list. Below the search box are the items on the list, or while there is text
 * in it, the items that can be added.
 */
class EditorView extends JPanel
{
	private static final int MAX_SHOWN_RESULTS = 30;
	static final int MAX_ITEMS_ADDED_AT_ONCE = 100;
	private static final Border EMPTY_BORDER = BorderFactory.createEmptyBorder();
	private static final Border WARNING_BORDER = new LineBorder(ColorScheme.PROGRESS_ERROR_COLOR)
	{
		@Override
		public Insets getBorderInsets(Component c, Insets insets)
		{
			// Keeps the row the same size and in line with the others
			insets.set(0, 0, 0, 0);
			return insets;
		}
	};

	private final DropListsPanel panel;
	private final DropListManager dropListManager;
	private final ItemLookup itemLookup;
	private final LeftClickTracker leftClickTracker;
	private final ItemManager itemManager;
	private final String listId;

	private final JLabel toggleLabel = DropListsPanel.createSmallLabel("");
	private final JTextField nameField = new JTextField();
	private final JTextField searchField = DropListsPanel.createSearchField("Add items by name", this::searchChanged);
	private final JPanel rows = new JPanel(new DynamicGridLayout(0, 1, 0, 2));
	private final JScrollPane scrollPane;

	// The items on the list by name, as different items can share one. Null until loaded.
	private Map<String, List<ListedItem>> itemsByName;
	private LeftClickTracker.Overrides overrides = LeftClickTracker.Overrides.EMPTY;

	// Cached search results for the current searchField text so pressing Enter does not re-scan.
	private String lastSearchText;
	private Map<String, Integer> lastSearchResults;
	// Cached item values for search results (itemId -> gp value), loaded lazily on the client thread.
	private final Map<Integer, Long> searchResultValues = new HashMap<>();
	private final Set<Integer> pendingValueIds = new HashSet<>();

	EditorView(DropListsPanel panel, DropListManager dropListManager, ItemLookup itemLookup,
		LeftClickTracker leftClickTracker, ItemManager itemManager, DropList list)
	{
		super(new BorderLayout(0, 8));
		this.panel = panel;
		this.dropListManager = dropListManager;
		this.itemLookup = itemLookup;
		this.leftClickTracker = leftClickTracker;
		this.itemManager = itemManager;
		this.listId = list.getId();
		setOpaque(false);

		rows.setBackground(ColorScheme.DARK_GRAY_COLOR);
		JPanel north = new JPanel(new BorderLayout());
		north.setBackground(ColorScheme.DARK_GRAY_COLOR);
		north.add(rows, BorderLayout.NORTH);
		scrollPane = new JScrollPane(north);
		scrollPane.setBorder(EMPTY_BORDER);
		scrollPane.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);

		JPanel center = new JPanel(new BorderLayout(0, 6));
		center.setOpaque(false);
		center.add(buildFields(list), BorderLayout.NORTH);
		center.add(scrollPane, BorderLayout.CENTER);

		add(buildHeader(list), BorderLayout.NORTH);
		add(center, BorderLayout.CENTER);

		refreshToggle();
		showRows();
		// Before the items, so that these are drawn only once
		refreshOverrides();
		loadItems();
	}

	void focusName()
	{
		// Select the placeholder name so that typing replaces it
		nameField.selectAll();
		nameField.requestFocusInWindow();
	}

	void focusSearch()
	{
		searchField.requestFocusInWindow();
	}

	private JPanel buildHeader(DropList list)
	{
		JButton backButton = new JButton("<");
		backButton.setPreferredSize(new Dimension(32, 24));
		backButton.setToolTipText("Back to lists");
		backButton.addActionListener(e -> panel.closeEditor());

		JCheckBox enabledBox = DropListsPanel.createCheckBox(list.isEnabled(), "Toggle left-click drop on/off",
			enabled ->
			{
				dropListManager.setListEnabled(listId, enabled);
				refreshOverrides();
			});

		JPanel toggle = new JPanel(new BorderLayout(4, 0));
		toggle.setOpaque(false);
		toggle.add(toggleLabel, BorderLayout.WEST);
		toggle.add(enabledBox, BorderLayout.EAST);

		JPanel header = new JPanel(new BorderLayout(6, 0));
		header.setOpaque(false);
		header.add(backButton, BorderLayout.WEST);
		header.add(toggle, BorderLayout.EAST);
		return header;
	}

	void refreshToggle()
	{
		toggleLabel.setText(dropListManager.isPaused() ? "All lists are off" : "Left-click drop");
	}

	void refreshRows()
	{
		if (itemsByName != null)
		{
			showRows();
		}
	}

	void refreshOverrides()
	{
		leftClickTracker.getOverrides(loaded ->
		{
			if (!panel.isOpen(this) || loaded.equals(overrides))
			{
				return;
			}
			overrides = loaded;
			if (itemsByName != null)
			{
				showRows();
			}
		});
	}

	private JPanel buildFields(DropList list)
	{
		DropListsPanel.styleField(nameField);
		nameField.setText(list.getName());
		nameField.addActionListener(e -> focusSearch());
		nameField.addFocusListener(new FocusAdapter()
		{
			@Override
			public void focusLost(FocusEvent e)
			{
				saveName();
			}
		});

		searchField.setToolTipText("<html>Separate several names with commas.<br>"
			+ "Use * for any text, such as Prayer potion*</html>");
		searchField.addActionListener(e -> addTypedItems());

		JPanel fields = new JPanel(new DynamicGridLayout(0, 1, 0, 6));
		fields.setOpaque(false);
		fields.add(DropListsPanel.createSmallLabel("List name"));
		fields.add(nameField);
		fields.add(DropListsPanel.createSmallLabel("Items"));
		fields.add(searchField);

		// BorderLayout leaves no gap while the status is hidden
		JPanel north = new JPanel(new BorderLayout(0, 6));
		north.setOpaque(false);
		north.add(fields, BorderLayout.NORTH);
		north.add(panel.getStatus(), BorderLayout.SOUTH);
		return north;
	}

	void saveName()
	{
		String name = nameField.getText().trim();
		// Losing focus because the view was replaced is too late to save
		if (panel.isOpen(this) && !name.isEmpty())
		{
			dropListManager.renameList(listId, name);
		}
	}

	/** Must be called after every change to the list's items. */
	void loadItems()
	{
		final List<Integer> itemIds = getItemIds();
		itemLookup.describe(itemIds, items ->
		{
			if (!panel.isOpen(this))
			{
				return;
			}
			if (!getItemIds().equals(itemIds))
			{
				loadItems();
				return;
			}

			itemsByName = new LinkedHashMap<>();
			items.forEach(item -> itemsByName.computeIfAbsent(item.getName(), n -> new ArrayList<>()).add(item));
			showRows();
		});
	}

	/** Incrementally applies item removals and additions without re-describing unchanged items. */
	void itemsUpdated(List<Integer> removed, List<Integer> added)
	{
		if (itemsByName == null)
		{
			loadItems();
			return;
		}

		if (!removed.isEmpty())
		{
			Set<Integer> removedSet = new HashSet<>(removed);
			for (Iterator<List<ListedItem>> it = itemsByName.values().iterator(); it.hasNext(); )
			{
				List<ListedItem> group = it.next();
				group.removeIf(item -> removedSet.contains(item.getId()));
				if (group.isEmpty())
				{
					it.remove();
				}
			}
		}

		if (added.isEmpty())
		{
			showRows();
			return;
		}

		Set<Integer> presentIds = new HashSet<>();
		for (List<ListedItem> group : itemsByName.values())
		{
			for (ListedItem item : group)
			{
				presentIds.add(item.getId());
			}
		}

		List<Integer> expectedItemIds = List.copyOf(getItemIds());
		Set<Integer> expectedSet = new HashSet<>(expectedItemIds);
		List<Integer> toDescribe = new ArrayList<>();
		for (int id : added)
		{
			if (expectedSet.contains(id) && presentIds.add(id))
			{
				toDescribe.add(id);
			}
		}

		if (toDescribe.isEmpty())
		{
			showRows();
			return;
		}

		itemLookup.describe(toDescribe, items ->
		{
			if (!panel.isOpen(this))
			{
				return;
			}
			if (!getItemIds().equals(expectedItemIds))
			{
				loadItems();
				return;
			}
			for (ListedItem item : items)
			{
				itemsByName.computeIfAbsent(item.getName(), n -> new ArrayList<>()).add(item);
			}
			showRows();
		});
	}

	private List<Integer> getItemIds()
	{
		return dropListManager.findList(listId).map(DropList::getItemIds).orElse(List.of());
	}

	private void searchChanged()
	{
		panel.clearStatus();
		scrollPane.getViewport().setViewPosition(new Point());
		showRows();
	}

	private void showRows()
	{
		rows.removeAll();
		String searchText = searchField.getText();
		List<String> typed = ItemLookup.splitNames(searchText);
		if (itemsByName == null)
		{
			rows.add(DropListsPanel.createSmallLabel("Loading items..."));
		}
		else if (!typed.isEmpty())
		{
			showResults(searchText, typed);
		}
		else if (itemsByName.isEmpty())
		{
			rows.add(DropListsPanel.createSmallLabel("<html>No items yet. Search above, or<br>"
				+ "right-click items in your inventory.</html>"));
		}
		else
		{
			itemsByName.forEach((name, items) -> rows.add(buildItemRow(name, items.get(0).getId())));
		}
		rows.revalidate();
		rows.repaint();
	}

	private void showResults(String searchText, List<String> typed)
	{
		Map<String, Integer> results = findResults(searchText, typed);
		if (isBulk(typed) && !results.isEmpty())
		{
			rows.add(DropListsPanel.createSmallLabel("Press Enter to add " + (results.size() == 1 ? "this item"
				: "these " + results.size() + " items")));
		}
		List<Integer> missingValueIds = null;
		boolean checkValue = itemLookup.hasValueThreshold();
		int shown = 0;
		for (Map.Entry<String, Integer> result : results.entrySet())
		{
			if (shown++ >= MAX_SHOWN_RESULTS)
			{
				break;
			}
			String name = result.getKey();
			int iconId = result.getValue();
			if (checkValue && !itemsByName.containsKey(name)
				&& !searchResultValues.containsKey(iconId) && pendingValueIds.add(iconId))
			{
				if (missingValueIds == null)
				{
					missingValueIds = new ArrayList<>();
				}
				missingValueIds.add(iconId);
			}
			rows.add(buildItemRow(name, iconId));
		}

		if (missingValueIds != null)
		{
			final List<Integer> requested = missingValueIds;
			itemLookup.getValues(requested, values ->
			{
				pendingValueIds.removeAll(requested);
				if (!panel.isOpen(this))
				{
					return;
				}
				boolean hasValuable = false;
				for (Map.Entry<Integer, Long> entry : values.entrySet())
				{
					searchResultValues.put(entry.getKey(), entry.getValue());
					if (itemLookup.isValuable(entry.getValue()))
					{
						hasValuable = true;
					}
				}
				if (hasValuable && !searchField.getText().isEmpty())
				{
					showRows();
				}
			});
		}

		if (results.isEmpty())
		{
			rows.add(DropListsPanel.createSmallLabel("No items found"));
		}
		else if (results.size() > MAX_SHOWN_RESULTS)
		{
			rows.add(DropListsPanel.createSmallLabel((results.size() - MAX_SHOWN_RESULTS) + " more not shown"));
		}
	}

	private static boolean isBulk(List<String> typed)
	{
		return typed.size() > 1 || typed.get(0).contains("*");
	}

	/** Returns the items the typed names could mean, with an item id to show for each. */
	private Map<String, Integer> findResults(String searchText, List<String> typed)
	{
		if (searchText.equals(lastSearchText) && lastSearchResults != null)
		{
			return lastSearchResults;
		}
		Map<String, Integer> results = isBulk(typed)
			? itemLookup.searchPatterns(typed)
			: itemLookup.search(typed.get(0));
		lastSearchText = searchText;
		lastSearchResults = results;
		return results;
	}

	private void addTypedItems()
	{
		String searchText = searchField.getText();
		List<String> typed = ItemLookup.splitNames(searchText);
		if (typed.isEmpty())
		{
			return;
		}

		Map<String, Integer> results = findResults(searchText, typed);
		Set<String> names;
		if (isBulk(typed))
		{
			if (results.size() > MAX_ITEMS_ADDED_AT_ONCE)
			{
				panel.showError("That matches " + results.size() + " items. Up to " + MAX_ITEMS_ADDED_AT_ONCE
					+ " can be added at once.");
				return;
			}

			names = ItemLookup.collectLookupNames(typed, results);
		}
		else
		{
			names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
			names.add(results.size() == 1 ? results.keySet().iterator().next() : typed.get(0));
		}

		addItems(names, remaining ->
		{
			if (panel.isOpen(this) && searchField.getText().equals(searchText))
			{
				// Leave only what was not added
				searchField.setText(String.join(", ", remaining));
			}
		});
	}

	private void addItems(Collection<String> names, Consumer<Set<String>> callback)
	{
		itemLookup.findItems(names, result ->
		{
			List<Integer> itemIds = result.getAllowedItemIds();
			if (!itemIds.isEmpty())
			{
				panel.updateItems(listId, List.of(), itemIds);
			}

			Set<String> remaining = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
			remaining.addAll(result.getUnknown());
			remaining.addAll(result.getBlockedByValue());
			callback.accept(remaining);
			if (panel.isOpen(this) && (!result.getBlockedByValue().isEmpty() || !result.getUnknown().isEmpty()))
			{
				panel.showError(itemLookup.describeNotAdded(result.getBlockedByValue(), result.getUnknown()));
			}
		});
	}

	private void removeItems(String name)
	{
		List<ListedItem> listed = itemsByName.get(name);
		List<Integer> itemIds = new ArrayList<>(listed.size());
		for (ListedItem item : listed)
		{
			itemIds.add(item.getId());
		}
		panel.updateItems(listId, itemIds, List.of());
	}

	/** A row with a button that removes the item if it is on the list, or else adds it. */
	private JPanel buildItemRow(String name, int iconId)
	{
		List<ListedItem> listedItems = itemsByName.get(name);
		boolean listed = listedItems != null;

		JPanel row = new JPanel(new BorderLayout(6, 0));
		row.setBackground(ColorScheme.DARKER_GRAY_COLOR);

		JPanel east = new JPanel(new BorderLayout());
		east.setOpaque(false);
		long value = 0;
		LeftClickTracker.OverrideInfo override = null;
		if (listed)
		{
			for (ListedItem item : listedItems)
			{
				if (item.getValue() > value)
				{
					value = item.getValue();
				}
				if (override == null && item.isDroppable())
				{
					override = overrides.find(item.getId());
				}
			}
		}
		else
		{
			value = searchResultValues.getOrDefault(iconId, 0L);
			override = overrides.find(iconId);
		}

		boolean valuable = itemLookup.isValuable(value);
		boolean blocked = !listed && valuable;
		if (valuable)
		{
			JLabel valueLabel = DropListsPanel.createSmallLabel(QuantityFormatter.quantityToStackSize(value) + " gp");
			valueLabel.setForeground(ColorScheme.PROGRESS_ERROR_COLOR);
			east.add(valueLabel, BorderLayout.CENTER);
		}

		if (override != null || valuable)
		{
			row.setBorder(WARNING_BORDER);
		}
		String tooltip = buildRowTooltip(name, listed, valuable, value, override);
		row.setToolTipText(tooltip);

		row.add(new ItemIcon(itemManager, iconId), BorderLayout.WEST);
		row.add(DropListsPanel.createNameLabel(name), BorderLayout.CENTER);

		Runnable action = () ->
		{
			if (isRepeatedClick())
			{
				// The first click already changed the rows, so this one is on the wrong item
				return;
			}

			if (listed)
			{
				removeItems(name);
			}
			else
			{
				addItems(List.of(name), remaining -> {});
			}
		};

		JButton button = new JButton(listed ? "×" : "+");
		SwingUtil.removeButtonDecorations(button);
		button.setFont(FontManager.getRunescapeBoldFont());
		button.setForeground(listed ? ColorScheme.PROGRESS_ERROR_COLOR
			: blocked ? ColorScheme.MEDIUM_GRAY_COLOR
			: ColorScheme.PROGRESS_COMPLETE_COLOR);
		button.setPreferredSize(new Dimension(24, 0));
		button.setBorder(EMPTY_BORDER);
		// Keep the cursor in the search box
		button.setFocusable(false);
		button.setEnabled(!blocked);
		button.setToolTipText(blocked ? tooltip : listed ? "Remove from this list" : "Add to this list");
		if (!blocked)
		{
			button.addActionListener(e -> action.run());
		}
		east.add(button, BorderLayout.EAST);
		row.add(east, BorderLayout.EAST);

		if (!listed && !blocked)
		{
			// Adding is easy to undo, so the whole row works like the button
			row.addMouseListener(new MouseAdapter()
			{
				@Override
				public void mousePressed(MouseEvent e)
				{
					if (SwingUtilities.isLeftMouseButton(e))
					{
						action.run();
					}
				}

				@Override
				public void mouseEntered(MouseEvent e)
				{
					row.setBackground(ColorScheme.DARKER_GRAY_HOVER_COLOR);
				}

				@Override
				public void mouseExited(MouseEvent e)
				{
					row.setBackground(ColorScheme.DARKER_GRAY_COLOR);
				}
			});
		}
		return row;
	}

	private String buildRowTooltip(String name, boolean listed, boolean valuable, long value,
		LeftClickTracker.OverrideInfo override)
	{
		String overrideText = null;
		if (override != null)
		{
			String source = override.getSource() == LeftClickTracker.Source.MENU_ENTRY_SWAPPER
				? "Menu Entry Swapper"
				: "another plugin";
			overrideText = "Overridden to " + override.getOption() + " by " + source;
		}

		if (valuable && !listed)
		{
			String valueLine = name + " is worth " + QuantityFormatter.formatNumber(value) + " gp";
			String blockedLine = "Cannot be added: at or above the "
				+ QuantityFormatter.formatNumber(itemLookup.getValueThreshold()) + " gp value threshold";
			StringBuilder html = new StringBuilder("<html>")
				.append(DropListsPanel.escape(valueLine))
				.append("<br>")
				.append(DropListsPanel.escape(blockedLine));
			if (overrideText != null)
			{
				html.append("<br>").append(DropListsPanel.escape(overrideText));
			}
			return html.append("</html>").toString();
		}

		if (overrideText == null)
		{
			return valuable ? name + " is worth " + QuantityFormatter.formatNumber(value) + " gp" : name;
		}

		if (valuable)
		{
			return "<html>" + DropListsPanel.escape(name + " is worth " + QuantityFormatter.formatNumber(value) + " gp")
				+ "<br>" + DropListsPanel.escape(overrideText) + "</html>";
		}
		return name + " - " + overrideText;
	}

	private static boolean isRepeatedClick()
	{
		AWTEvent event = EventQueue.getCurrentEvent();
		return event instanceof MouseEvent && ((MouseEvent) event).getClickCount() > 1;
	}
}

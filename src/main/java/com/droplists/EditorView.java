package com.droplists;

import java.awt.AWTEvent;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.EventQueue;
import java.awt.Point;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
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
	private static final int MAX_ITEMS_ADDED_AT_ONCE = 100;
	private static final int MAX_REPORTED_NAMES = 5;

	private final DropListsPanel panel;
	private final DropListManager dropListManager;
	private final ItemLookup itemLookup;
	private final ItemManager itemManager;
	private final String listId;

	private final JLabel toggleLabel = DropListsPanel.createSmallLabel("");
	private final JTextField nameField = new JTextField();
	private final JTextField searchField = new JTextField();
	private final JPanel rows = new JPanel(new DynamicGridLayout(0, 1, 0, 2));
	private final JScrollPane scrollPane;

	// The items on the list by name, as different items can share one. Null until loaded.
	private Map<String, List<ListedItem>> itemsByName;

	EditorView(DropListsPanel panel, DropListManager dropListManager, ItemLookup itemLookup, ItemManager itemManager,
		DropList list)
	{
		super(new BorderLayout(0, 8));
		this.panel = panel;
		this.dropListManager = dropListManager;
		this.itemLookup = itemLookup;
		this.itemManager = itemManager;
		this.listId = list.getId();
		setOpaque(false);

		rows.setBackground(ColorScheme.DARK_GRAY_COLOR);
		JPanel north = new JPanel(new BorderLayout());
		north.setBackground(ColorScheme.DARK_GRAY_COLOR);
		north.add(rows, BorderLayout.NORTH);
		scrollPane = new JScrollPane(north);
		scrollPane.setBorder(BorderFactory.createEmptyBorder());
		scrollPane.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);

		JPanel center = new JPanel(new BorderLayout(0, 6));
		center.setOpaque(false);
		center.add(buildFields(list), BorderLayout.NORTH);
		center.add(scrollPane, BorderLayout.CENTER);

		add(buildHeader(list), BorderLayout.NORTH);
		add(center, BorderLayout.CENTER);

		refreshToggle();
		showRows();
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
			enabled -> dropListManager.setListEnabled(listId, enabled));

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

	private JPanel buildFields(DropList list)
	{
		styleField(nameField);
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

		styleField(searchField);
		searchField.putClientProperty("JTextField.placeholderText", "Add items by name");
		searchField.putClientProperty("JTextField.showClearButton", true);
		searchField.setToolTipText("<html>Separate several names with commas.<br>"
			+ "Use * for any text, such as Prayer potion*</html>");
		searchField.addActionListener(e -> addTypedItems());
		searchField.getDocument().addDocumentListener(new DocumentListener()
		{
			@Override
			public void insertUpdate(DocumentEvent e)
			{
				searchChanged();
			}

			@Override
			public void removeUpdate(DocumentEvent e)
			{
				searchChanged();
			}

			@Override
			public void changedUpdate(DocumentEvent e)
			{
			}
		});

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

	private static void styleField(JTextField field)
	{
		field.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		field.setForeground(Color.WHITE);
		field.setCaretColor(Color.WHITE);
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
			if (!panel.isOpen(this) || !getItemIds().equals(itemIds))
			{
				// Closed, or changed again and about to be loaded again
				return;
			}

			itemsByName = new LinkedHashMap<>();
			items.forEach(item -> itemsByName.computeIfAbsent(item.getName(), n -> new ArrayList<>()).add(item));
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
		List<String> typed = splitNames(searchField.getText());
		if (itemsByName == null)
		{
			rows.add(DropListsPanel.createSmallLabel("Loading items..."));
		}
		else if (!typed.isEmpty())
		{
			showResults(typed);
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

	private void showResults(List<String> typed)
	{
		Map<String, Integer> results = findResults(typed);
		if (isBulk(typed) && !results.isEmpty())
		{
			rows.add(DropListsPanel.createSmallLabel("Press Enter to add " + (results.size() == 1 ? "this item"
				: "these " + results.size() + " items")));
		}
		results.entrySet().stream().limit(MAX_SHOWN_RESULTS).forEach(result ->
			rows.add(buildItemRow(result.getKey(), result.getValue())));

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
	private Map<String, Integer> findResults(List<String> typed)
	{
		if (!isBulk(typed))
		{
			return itemLookup.search(typed.get(0));
		}
		return itemLookup.searchPatterns(typed);
	}

	private void addTypedItems()
	{
		List<String> typed = splitNames(searchField.getText());
		if (typed.isEmpty())
		{
			return;
		}

		Map<String, Integer> results = findResults(typed);
		Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
		if (isBulk(typed))
		{
			if (results.size() > MAX_ITEMS_ADDED_AT_ONCE)
			{
				panel.showError("That matches " + results.size() + " items. Up to " + MAX_ITEMS_ADDED_AT_ONCE
					+ " can be added at once.");
				return;
			}

			names.addAll(results.keySet());
			// Names without a match may still be in the inventory, and are reported otherwise
			for (String name : typed)
			{
				if (results.keySet().stream().map(String::toLowerCase).noneMatch(ItemLookup.toMatcher(name)))
				{
					names.add(name);
				}
			}
		}
		else
		{
			names.add(results.size() == 1 ? results.keySet().iterator().next() : typed.get(0));
		}

		final String text = searchField.getText();
		addItems(names, unknown ->
		{
			if (panel.isOpen(this) && searchField.getText().equals(text))
			{
				// Leave only what needs correcting
				searchField.setText(String.join(", ", unknown));
			}
		});
	}

	private void addItems(Collection<String> names, Consumer<Set<String>> callback)
	{
		itemLookup.findItems(names, found ->
		{
			List<Integer> itemIds = found.values().stream().flatMap(List::stream).collect(Collectors.toList());
			panel.updateItems(listId, List.of(), itemIds);

			Set<String> unknown = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
			unknown.addAll(names);
			unknown.removeAll(found.keySet());
			callback.accept(unknown);
			if (!unknown.isEmpty())
			{
				panel.showError(describeUnknown(unknown));
			}
		});
	}

	private static String describeUnknown(Set<String> names)
	{
		String unmatched = names.stream().limit(MAX_REPORTED_NAMES).collect(Collectors.joining(", "));
		if (names.size() > MAX_REPORTED_NAMES)
		{
			unmatched += " and " + (names.size() - MAX_REPORTED_NAMES) + " more";
		}
		return "Not added, no item is called: " + unmatched
			+ ". Check the spelling, or right-click the item in your inventory.";
	}

	private void removeItems(String name)
	{
		List<Integer> itemIds = itemsByName.get(name).stream().map(ListedItem::getId).collect(Collectors.toList());
		panel.updateItems(listId, itemIds, List.of());
	}

	/** A row with a button that removes the item if it is on the list, or else adds it. */
	private JPanel buildItemRow(String name, int iconId)
	{
		boolean listed = itemsByName.containsKey(name);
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
				addItems(List.of(name), unknown -> {});
			}
		};

		JPanel row = new JPanel(new BorderLayout(6, 0));
		row.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		row.setToolTipText(name);

		JPanel east = new JPanel(new BorderLayout());
		east.setOpaque(false);
		long value = itemsByName.getOrDefault(name, List.of()).stream().mapToLong(ListedItem::getValue).max().orElse(0);
		if (itemLookup.isValuable(value))
		{
			JLabel valueLabel = DropListsPanel.createSmallLabel(QuantityFormatter.quantityToStackSize(value) + " gp");
			valueLabel.setForeground(ColorScheme.PROGRESS_ERROR_COLOR);
			east.add(valueLabel, BorderLayout.CENTER);
			row.setToolTipText(name + " is worth " + QuantityFormatter.formatNumber(value) + " gp");
		}

		row.add(new ItemIcon(itemManager, iconId), BorderLayout.WEST);
		row.add(DropListsPanel.createNameLabel(name), BorderLayout.CENTER);

		JButton button = new JButton(listed ? "×" : "+");
		SwingUtil.removeButtonDecorations(button);
		button.setFont(FontManager.getRunescapeBoldFont());
		button.setForeground(listed ? ColorScheme.PROGRESS_ERROR_COLOR : ColorScheme.PROGRESS_COMPLETE_COLOR);
		button.setPreferredSize(new Dimension(24, 0));
		button.setBorder(BorderFactory.createEmptyBorder());
		// Keep the cursor in the search box
		button.setFocusable(false);
		button.setToolTipText(listed ? "Remove from this list" : "Add to this list");
		button.addActionListener(e -> action.run());
		east.add(button, BorderLayout.EAST);
		row.add(east, BorderLayout.EAST);

		if (!listed)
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

	private static boolean isRepeatedClick()
	{
		AWTEvent event = EventQueue.getCurrentEvent();
		return event instanceof MouseEvent && ((MouseEvent) event).getClickCount() > 1;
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
}

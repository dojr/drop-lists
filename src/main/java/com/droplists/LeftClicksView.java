package com.droplists;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.GridLayout;
import java.awt.Point;
import java.util.ArrayList;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.border.EmptyBorder;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.DynamicGridLayout;
import net.runelite.client.ui.FontManager;

/**
 * Shows what changes the left-click of inventory items: the active drop lists, and each item
 * changed by another plugin. Searching also finds the items on the active drop lists.
 */
class LeftClicksView extends JPanel
{
	private final DropListManager dropListManager;
	private final LeftClickTracker leftClickTracker;
	private final ItemManager itemManager;
	private final JTextField searchField = DropListsPanel.createSearchField("Search lists and items", this::searchChanged);
	private final JPanel rows = new JPanel(new DynamicGridLayout(0, 1, 0, 2));
	private final JScrollPane scrollPane;

	// Null until loaded
	private List<ChangedClick> clicks;

	LeftClicksView(DropListManager dropListManager, LeftClickTracker leftClickTracker, ItemManager itemManager)
	{
		super(new BorderLayout(0, 8));
		this.dropListManager = dropListManager;
		this.leftClickTracker = leftClickTracker;
		this.itemManager = itemManager;
		setOpaque(false);

		rows.setBackground(ColorScheme.DARK_GRAY_COLOR);
		JPanel north = new JPanel(new BorderLayout());
		north.setBackground(ColorScheme.DARK_GRAY_COLOR);
		north.add(rows, BorderLayout.NORTH);
		scrollPane = new JScrollPane(north);
		scrollPane.setBorder(BorderFactory.createEmptyBorder());
		scrollPane.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);

		JPanel header = new JPanel(new BorderLayout(0, 6));
		header.setOpaque(false);
		header.add(searchField, BorderLayout.NORTH);
		header.add(DropListsPanel.createSmallLabel("<html>What changes the left-click of items.<br>"
			+ "Hover items to check for other plugins.</html>"), BorderLayout.CENTER);

		add(header, BorderLayout.NORTH);
		add(scrollPane, BorderLayout.CENTER);
	}

	void refresh()
	{
		leftClickTracker.getChangedClicks(changedClicks ->
		{
			clicks = changedClicks;
			showRows();
		});
	}

	private void searchChanged()
	{
		scrollPane.getViewport().setViewPosition(new Point());
		showRows();
	}

	private void showRows()
	{
		if (clicks == null)
		{
			return;
		}

		rows.removeAll();
		String search = searchField.getText().trim().toLowerCase();
		for (ChangedClick.Source source : ChangedClick.Source.values())
		{
			List<JPanel> found = new ArrayList<>();
			if (source == ChangedClick.Source.DROP_LISTS && !dropListManager.isPaused())
			{
				dropListManager.getLists().stream()
					.filter(list -> list.isEnabled() && list.getName().toLowerCase().contains(search))
					.forEach(list -> found.add(buildListRow(list)));
			}
			// The lists stand for their items, unless looking for one
			if (source != ChangedClick.Source.DROP_LISTS || !search.isEmpty())
			{
				clicks.stream()
					.filter(click -> click.getSource() == source && click.getName().toLowerCase().contains(search))
					.forEach(click -> found.add(buildRow(click)));
			}

			if (!found.isEmpty())
			{
				rows.add(buildHeading(source));
				found.forEach(rows::add);
			}
		}

		if (rows.getComponentCount() == 0)
		{
			rows.add(DropListsPanel.createSmallLabel(search.isEmpty() ? "No changes found" : "Nothing found"));
		}
		rows.revalidate();
		rows.repaint();
	}

	private static JLabel buildHeading(ChangedClick.Source source)
	{
		String text = source == ChangedClick.Source.DROP_LISTS ? "Drop Lists"
			: source == ChangedClick.Source.MENU_ENTRY_SWAPPER ? "Menu Entry Swapper"
			: "Other plugins";
		JLabel heading = new JLabel(text);
		heading.setForeground(Color.WHITE);
		heading.setFont(FontManager.getRunescapeBoldFont());
		heading.setBorder(new EmptyBorder(8, 0, 2, 0));
		if (source == ChangedClick.Source.MENU_ENTRY_SWAPPER)
		{
			heading.setToolTipText("These also apply to other versions of the item, such as other doses");
		}
		else if (source == ChangedClick.Source.OTHER)
		{
			heading.setToolTipText("<html>Seen while hovering. RuneLite does not tell which plugin made the change.<br>"
				+ "Menu Entry Swapper's built-in swaps are listed here too.</html>");
		}
		return heading;
	}

	private static JPanel buildListRow(DropList list)
	{
		JPanel row = new JPanel(new BorderLayout(6, 0));
		row.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		row.setBorder(new EmptyBorder(6, 6, 6, 6));
		row.setToolTipText(list.getName());
		row.add(DropListsPanel.createNameLabel(list.getName()), BorderLayout.CENTER);
		row.add(ListsView.createCountLabel(list), BorderLayout.EAST);
		return row;
	}

	private JPanel buildRow(ChangedClick click)
	{
		boolean unchanged = click.getOption().equals(click.getOriginalOption());
		JLabel options = DropListsPanel.createNameLabel((unchanged ? "Stays " + click.getOption()
			: click.getOriginalOption() + " -> " + click.getOption())
			+ (click.isOverridesDrop() ? ", not Drop" : ""));
		options.setFont(FontManager.getRunescapeSmallFont());
		options.setForeground(click.isOverridesDrop() ? ColorScheme.PROGRESS_ERROR_COLOR : ColorScheme.LIGHT_GRAY_COLOR);

		JPanel text = new JPanel(new GridLayout(2, 1));
		text.setOpaque(false);
		text.add(DropListsPanel.createNameLabel(click.getName()));
		text.add(options);

		JPanel row = new JPanel(new BorderLayout(6, 0));
		row.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		row.setToolTipText(click.getName() + (click.isOverridesDrop() ? " is on a drop list, but this overrides it" : ""));
		row.add(new ItemIcon(itemManager, click.getItemId()), BorderLayout.WEST);
		row.add(text, BorderLayout.CENTER);
		return row;
	}
}

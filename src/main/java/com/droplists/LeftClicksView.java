package com.droplists;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.GridLayout;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.border.EmptyBorder;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.DynamicGridLayout;
import net.runelite.client.ui.FontManager;

/**
 * Shows every inventory item whose left-click was changed, and by what.
 */
class LeftClicksView extends JPanel
{
	private final LeftClickTracker leftClickTracker;
	private final ItemManager itemManager;
	private final JPanel rows = new JPanel(new DynamicGridLayout(0, 1, 0, 2));

	LeftClicksView(LeftClickTracker leftClickTracker, ItemManager itemManager)
	{
		super(new BorderLayout(0, 8));
		this.leftClickTracker = leftClickTracker;
		this.itemManager = itemManager;
		setOpaque(false);

		rows.setBackground(ColorScheme.DARK_GRAY_COLOR);
		JPanel north = new JPanel(new BorderLayout());
		north.setBackground(ColorScheme.DARK_GRAY_COLOR);
		north.add(rows, BorderLayout.NORTH);
		JScrollPane scrollPane = new JScrollPane(north);
		scrollPane.setBorder(BorderFactory.createEmptyBorder());
		scrollPane.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);

		add(DropListsPanel.createSmallLabel("<html>Inventory items with a changed left-click.<br>"
			+ "Hover items to check for other plugins.</html>"), BorderLayout.NORTH);
		add(scrollPane, BorderLayout.CENTER);
	}

	void refresh()
	{
		leftClickTracker.getChangedClicks(this::showClicks);
	}

	private void showClicks(List<ChangedClick> clicks)
	{
		rows.removeAll();
		ChangedClick.Source source = null;
		for (ChangedClick click : clicks)
		{
			if (click.getSource() != source)
			{
				source = click.getSource();
				rows.add(buildHeading(source));
			}
			rows.add(buildRow(click));
		}

		if (clicks.isEmpty())
		{
			rows.add(DropListsPanel.createSmallLabel("No changes found"));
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

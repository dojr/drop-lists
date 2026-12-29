package com.droplists;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.GridLayout;
import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JLayeredPane;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.border.Border;
import javax.swing.border.EmptyBorder;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.components.DragAndDropReorderPane;
import net.runelite.client.ui.components.MouseDragEventForwarder;
import net.runelite.client.util.ImageUtil;
import net.runelite.client.util.LinkBrowser;
import net.runelite.client.util.SwingUtil;

/**
 * Shows all lists.
 */
@Slf4j
class ListsView extends JPanel
{
	private static final String GITHUB_URL = "https://github.com/dojr/drop-lists";
	private static final Color OFF_COLOR = new Color(125, 125, 125);
	private static final Icon GITHUB_ICON;
	private static final Icon GITHUB_HOVER_ICON;
	private static final Border EMPTY_BORDER = BorderFactory.createEmptyBorder();
	private static final Border SCROLL_BORDER = BorderFactory.createEmptyBorder(4, 0, 0, 0);
	private static final Border ROW_BORDER = new EmptyBorder(0, 0, 4, 0);
	private static final Border ROW_BUTTON_BORDER = BorderFactory.createCompoundBorder(
		BorderFactory.createLineBorder(ColorScheme.MEDIUM_GRAY_COLOR, 1),
		new EmptyBorder(4, 6, 4, 6));

	static
	{
		BufferedImage githubIcon = ImageUtil.loadImageResource(ListsView.class, "github.png");
		GITHUB_ICON = new ImageIcon(ImageUtil.alphaOffset(githubIcon, 0.6f));
		GITHUB_HOVER_ICON = new ImageIcon(githubIcon);
	}

	private final DropListsPanel panel;
	private final DropListManager dropListManager;
	private final ItemLookup itemLookup;
	private final JPanel actionsPanel = new JPanel(new BorderLayout(0, 4));
	private final DragAndDropReorderPane rows = new DragAndDropReorderPane();
	private final MouseAdapter dragForwarder = new MouseDragEventForwarder(rows);
	private final JLabel title = new JLabel();
	private final JCheckBox allBox;
	private final JLabel emptyLabel = DropListsPanel.createSmallLabel("No lists yet. Create one to get started.");

	ListsView(DropListsPanel panel, DropListManager dropListManager, ItemLookup itemLookup)
	{
		super(new BorderLayout(0, 8));
		this.panel = panel;
		this.dropListManager = dropListManager;
		this.itemLookup = itemLookup;
		setOpaque(false);

		allBox = DropListsPanel.createCheckBox(true, "<html>Turn all lists off, and back on again as they were.<br>"
			+ "You can set a hotkey for this in the plugin's settings.</html>", on -> panel.setPaused(!on));

		JLabel priorityNote = DropListsPanel.createSmallLabel("<html>Active lists have priority over other<br>"
			+ "plugins for left-click drop. Disable<br>when done with an activity.</html>");

		JPanel header = new JPanel(new BorderLayout(0, 4));
		header.setOpaque(false);
		header.add(buildTitle(), BorderLayout.NORTH);
		header.add(priorityNote, BorderLayout.SOUTH);

		JPanel lists = new JPanel(new BorderLayout(0, 8));
		lists.setOpaque(false);
		lists.add(buildActions(), BorderLayout.NORTH);
		lists.add(buildLists(), BorderLayout.CENTER);

		add(header, BorderLayout.NORTH);
		add(lists, BorderLayout.CENTER);
	}

	void attachStatus()
	{
		if (panel.getStatus().getParent() != actionsPanel)
		{
			actionsPanel.add(panel.getStatus(), BorderLayout.SOUTH);
			actionsPanel.revalidate();
		}
	}

	private JPanel buildTitle()
	{
		JButton githubButton = new JButton(GITHUB_ICON);
		githubButton.setRolloverIcon(GITHUB_HOVER_ICON);
		SwingUtil.removeButtonDecorations(githubButton);
		githubButton.setBorder(EMPTY_BORDER);
		githubButton.setToolTipText("Open Drop Lists on GitHub");
		githubButton.addActionListener(e -> LinkBrowser.browse(GITHUB_URL));

		JPanel titleRow = new JPanel(new BorderLayout(6, 0));
		titleRow.setOpaque(false);
		titleRow.add(allBox, BorderLayout.WEST);
		titleRow.add(title, BorderLayout.CENTER);
		titleRow.add(githubButton, BorderLayout.EAST);
		return titleRow;
	}

	private JPanel buildActions()
	{
		JButton newListButton = new JButton("New list");
		newListButton.addActionListener(e -> panel.createList());

		JButton importButton = new JButton("Import list");
		importButton.setToolTipText("Create a list from copied list data or comma-separated item names");
		importButton.addActionListener(e -> importListFromClipboard());

		JPanel buttons = new JPanel(new GridLayout(1, 2, 4, 0));
		buttons.setOpaque(false);
		buttons.add(newListButton);
		buttons.add(importButton);

		// BorderLayout leaves no gap while the status is hidden
		actionsPanel.setOpaque(false);
		actionsPanel.add(buttons, BorderLayout.CENTER);
		actionsPanel.add(panel.getStatus(), BorderLayout.SOUTH);
		return actionsPanel;
	}

	private JScrollPane buildLists()
	{
		rows.addDragListener(row -> dropListManager.sortLists(
			Arrays.stream(rows.getComponents()).map(Component::getName).collect(Collectors.toList())));
		refresh();

		JPanel north = new JPanel(new BorderLayout());
		north.setBackground(ColorScheme.DARK_GRAY_COLOR);
		north.add(emptyLabel, BorderLayout.NORTH);
		north.add(rows, BorderLayout.CENTER);

		// Without this, the rows would stretch to fill the panel
		JPanel top = new JPanel(new BorderLayout());
		top.setBackground(ColorScheme.DARK_GRAY_COLOR);
		top.add(north, BorderLayout.NORTH);

		JScrollPane scrollPane = new JScrollPane(top);
		scrollPane.setBorder(SCROLL_BORDER);
		scrollPane.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
		return scrollPane;
	}

	/** Must be called after every change to the lists. */
	void refresh()
	{
		boolean paused = dropListManager.isPaused();
		allBox.setSelected(!paused);
		title.setText(paused ? "Drop Lists (all off)" : "Drop Lists");
		title.setForeground(paused ? OFF_COLOR : Color.WHITE);

		rows.removeAll();
		dropListManager.getLists().forEach(list -> rows.add(buildRow(list)));
		emptyLabel.setVisible(dropListManager.getLists().isEmpty());
		rows.revalidate();
		rows.repaint();
	}

	private JPanel buildRow(DropList list)
	{
		JLabel nameLabel = DropListsPanel.createNameLabel(list.getName());
		nameLabel.setFont(FontManager.getRunescapeBoldFont());
		JLabel countLabel = createCountLabel(list);

		JButton editButton = new JButton();
		editButton.setLayout(new BorderLayout(6, 0));
		editButton.add(nameLabel, BorderLayout.CENTER);
		editButton.add(countLabel, BorderLayout.EAST);
		editButton.setBackground(ColorScheme.DARK_GRAY_HOVER_COLOR);
		editButton.setFocusPainted(false);
		editButton.setContentAreaFilled(false);
		editButton.setOpaque(false);
		editButton.setBorder(ROW_BUTTON_BORDER);
		editButton.setToolTipText("Click to edit, drag to reorder, right-click for more");
		editButton.addActionListener(e -> panel.openEditor(list.getId()));
		editButton.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mouseEntered(MouseEvent e)
			{
				editButton.setContentAreaFilled(true);
			}

			@Override
			public void mouseExited(MouseEvent e)
			{
				editButton.setContentAreaFilled(false);
			}
		});

		nameLabel.setForeground(getNameColor(list));
		JCheckBox enabledBox = DropListsPanel.createCheckBox(list.isEnabled(), "Toggle left-click drop on/off", enabled ->
		{
			dropListManager.setListEnabled(list.getId(), enabled);
			nameLabel.setForeground(getNameColor(list));
		});

		JMenuItem copyItem = new JMenuItem("Copy list");
		copyItem.addActionListener(e -> copyListToClipboard(list));

		JMenuItem deleteItem = new JMenuItem("Delete list");
		deleteItem.addActionListener(e ->
		{
			int index = dropListManager.getLists().indexOf(list);
			dropListManager.deleteList(list);
			panel.showMessage("Deleted " + list.getName(), "Undo", () ->
			{
				dropListManager.restoreList(list, index);
				refresh();
			});
			refresh();
		});

		JPopupMenu popupMenu = new JPopupMenu();
		popupMenu.add(copyItem);
		popupMenu.add(deleteItem);

		JPanel row = new JPanel(new BorderLayout(6, 0));
		row.setName(list.getId());
		row.setOpaque(false);
		row.setBorder(ROW_BORDER);
		row.setComponentPopupMenu(popupMenu);
		editButton.setComponentPopupMenu(popupMenu);
		row.add(enabledBox, BorderLayout.WEST);
		row.add(editButton, BorderLayout.CENTER);
		makeDraggable(row, editButton);
		return row;
	}

	private static JLabel createCountLabel(DropList list)
	{
		int itemCount = list.getItemIds().size();
		return DropListsPanel.createSmallLabel(itemCount + (itemCount == 1 ? " item" : " items"));
	}

	private Color getNameColor(DropList list)
	{
		return list.isEnabled() && !dropListManager.isPaused() ? Color.WHITE : OFF_COLOR;
	}

	/** Lets a row be moved by dragging its button, without that counting as a click. */
	private void makeDraggable(JPanel row, JButton button)
	{
		button.addMouseListener(dragForwarder);
		button.addMouseMotionListener(dragForwarder);
		button.addMouseMotionListener(new MouseMotionAdapter()
		{
			@Override
			public void mouseDragged(MouseEvent e)
			{
				if (JLayeredPane.getLayer(row) == JLayeredPane.DRAG_LAYER)
				{
					button.getModel().setArmed(false);
					button.getModel().setPressed(false);
					rows.scrollRectToVisible(row.getBounds());
				}
			}
		});
	}

	private void copyListToClipboard(DropList list)
	{
		try
		{
			Toolkit.getDefaultToolkit().getSystemClipboard()
				.setContents(new StringSelection(dropListManager.exportList(list)), null);
			panel.showMessage("Copied " + list.getName() + " to the clipboard");
		}
		catch (IllegalStateException ex)
		{
			// Another application is holding the clipboard
			log.debug("Failed to copy list", ex);
			panel.showError("The clipboard is in use, try again.");
		}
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
		String trimmed = data == null ? "" : data.trim();
		if (trimmed.isEmpty())
		{
			showClipboardImportError();
			return;
		}

		if (trimmed.startsWith("{"))
		{
			DropList parsed = dropListManager.parseJsonImport(trimmed);
			if (parsed == null)
			{
				showClipboardImportError();
				return;
			}
			importParsedList(parsed);
			return;
		}

		importCommaSeparatedList(trimmed);
	}

	private void importParsedList(DropList parsed)
	{
		if (parsed.getItemIds().isEmpty() || !itemLookup.hasValueThreshold())
		{
			DropList created = dropListManager.addImportedList(parsed.getName(), parsed.getItemIds(),
				parsed.getNotedItemIds());
			panel.openEditor(created.getId());
			return;
		}

		itemLookup.filterByValue(parsed.getItemIds(), result ->
		{
			DropList created = dropListManager.addImportedList(parsed.getName(), result.getAllowedIds(),
				parsed.getNotedItemIds());
			panel.openEditor(created.getId());
			if (!result.getBlockedNames().isEmpty())
			{
				panel.showError(itemLookup.describeNotAdded(result.getBlockedNames(), Set.of()));
			}
		});
	}

	private void importCommaSeparatedList(String text)
	{
		List<String> typed = ItemLookup.splitNames(text);
		if (typed.isEmpty())
		{
			showClipboardImportError();
			return;
		}

		Map<String, Integer> matched = itemLookup.searchPatterns(typed);
		if (matched.isEmpty())
		{
			showClipboardImportError();
			return;
		}

		boolean hasWildcard = false;
		for (String token : typed)
		{
			if (token.indexOf('*') >= 0)
			{
				hasWildcard = true;
				break;
			}
		}
		if (hasWildcard && matched.size() > EditorView.MAX_ITEMS_ADDED_AT_ONCE)
		{
			panel.showError("That matches " + matched.size() + " items. Up to "
				+ EditorView.MAX_ITEMS_ADDED_AT_ONCE + " can be added at once.");
			return;
		}

		Set<String> names = ItemLookup.collectLookupNames(typed, matched);
		itemLookup.findItems(names, result ->
		{
			List<Integer> allowedIds = result.getAllowedItemIds();
			if (allowedIds.isEmpty())
			{
				if (!result.getBlockedByValue().isEmpty())
				{
					panel.showError(itemLookup.describeNotAdded(result.getBlockedByValue(), result.getUnknown()));
				}
				else
				{
					showClipboardImportError();
				}
				return;
			}

			DropList created = dropListManager.addImportedList("Imported list", allowedIds, Set.of());
			panel.openEditor(created.getId(), true);
			if (!result.getBlockedByValue().isEmpty() || !result.getUnknown().isEmpty())
			{
				panel.showError(itemLookup.describeNotAdded(result.getBlockedByValue(), result.getUnknown()));
			}
		});
	}

	private void showClipboardImportError()
	{
		panel.showError("The clipboard does not contain a drop list or known item names."
			+ " Use \"Copy list\" on a list, or copy comma-separated item names.");
	}
}

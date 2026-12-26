package com.droplists;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import javax.inject.Inject;
import javax.inject.Singleton;
import javax.swing.SwingUtilities;
import lombok.Setter;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.ItemComposition;
import net.runelite.api.KeyCode;
import net.runelite.api.MenuEntry;
import net.runelite.api.events.PostMenuSort;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetUtil;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.ItemVariationMapping;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.util.Text;

/**
 * Finds out which inventory items have a changed left-click. What Drop Lists and RuneLite's Menu
 * Entry Swapper do is known from their settings. Other plugins only change the menu of the item
 * under the mouse, so their changes are recorded as they are seen.
 */
@Singleton
class LeftClickTracker
{
	static final String SWAPPER_CONFIG_GROUP = "menuentryswapper";
	private static final String SWAPPER_NAME = "Menu Entry Swapper";
	private static final String SWAPPER_ENABLED_KEY = "leftClickCustomization";
	private static final String SWAPPER_ITEM_PREFIX = "item_";
	private static final String USE = "Use";
	private static final String DROP = "Drop";

	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private ConfigManager configManager;

	@Inject
	private ItemManager itemManager;

	@Inject
	private PluginManager pluginManager;

	@Inject
	private MenuEntrySwapService menuEntrySwapService;

	/** Called on the client thread when a change by another plugin is seen for the first time or is gone. */
	@Setter
	private Runnable changeListener = () -> {};

	// Left-click options that the settings do not explain, by item. Only used on the client thread.
	private final Map<Integer, String> seenOptions = new HashMap<>();
	private int lastItemId = -1;
	private String lastOption;

	/** Forgets what was seen, as it may no longer be true. Safe to call from any thread. */
	void clear()
	{
		clientThread.invoke(() ->
		{
			lastItemId = -1;
			if (!seenOptions.isEmpty())
			{
				seenOptions.clear();
				changeListener.run();
			}
		});
	}

	// Runs last, to see the menu as every other plugin left it
	@Subscribe(priority = -1000)
	public void onPostMenuSort(PostMenuSort event)
	{
		// Holding Shift or using an item or spell changes the left-click for that moment only
		if (client.isMenuOpen() || client.isWidgetSelected() || client.isKeyPressed(KeyCode.KC_SHIFT))
		{
			return;
		}

		MenuEntry[] entries = client.getMenu().getMenuEntries();
		if (entries.length == 0)
		{
			return;
		}

		MenuEntry leftClick = entries[entries.length - 1];
		Widget widget = leftClick.getWidget();
		if (widget == null || widget.getItemId() <= 0
			|| WidgetUtil.componentToInterface(widget.getId()) != InterfaceID.INVENTORY)
		{
			return;
		}

		int itemId = widget.getItemId();
		String option = Text.removeTags(leftClick.getOption());
		if (itemId == lastItemId && option.equals(lastOption))
		{
			return;
		}
		lastItemId = itemId;
		lastOption = option;

		boolean expected = option.equals(getExpectedOption(itemManager.getItemComposition(itemId), isSwapperActive()));
		String before = expected ? seenOptions.remove(itemId) : seenOptions.put(itemId, option);
		if (!Objects.equals(before, expected ? null : option))
		{
			changeListener.run();
		}
	}

	/** Returns the left-click option an item should have going by the settings. */
	private String getExpectedOption(ItemComposition item, boolean swapperActive)
	{
		// Runs after Drop Lists, so it has the last word
		String option = swapperActive ? getSwapperOption(item) : null;
		if (option != null)
		{
			return option;
		}
		return isDropped(item) ? DROP : getOriginalOption(item);
	}

	private boolean isDropped(ItemComposition item)
	{
		return menuEntrySwapService.isActive(item.getId()) && Arrays.asList(item.getInventoryActions()).contains(DROP);
	}

	/** The game puts the first of an item's first three options above Use. */
	private static String getOriginalOption(ItemComposition item)
	{
		return Arrays.stream(item.getInventoryActions())
			.limit(3)
			.filter(action -> action != null && !action.isEmpty())
			.findFirst().orElse(USE);
	}

	private boolean isSwapperActive()
	{
		return !"false".equals(configManager.getConfiguration(SWAPPER_CONFIG_GROUP, SWAPPER_ENABLED_KEY))
			&& pluginManager.getPlugins().stream()
			.anyMatch(plugin -> plugin.getName().equals(SWAPPER_NAME) && pluginManager.isPluginActive(plugin));
	}

	/** Returns the left-click option set for an item in Menu Entry Swapper, or null. */
	private String getSwapperOption(ItemComposition item)
	{
		// One item stands for all its variations
		String config = configManager.getConfiguration(SWAPPER_CONFIG_GROUP,
			SWAPPER_ITEM_PREFIX + ItemVariationMapping.map(item.getId()));
		if (config == null || config.isEmpty())
		{
			return null;
		}

		int number = Integer.parseInt(config);
		if (number == -1)
		{
			return USE;
		}

		String[] options = item.getInventoryActions();
		if (number >= 0 && number < options.length)
		{
			return options[number];
		}

		// Options in a submenu are saved as the hash code of their text
		String[][] submenus = item.getSubops();
		return submenus == null ? null : Arrays.stream(submenus)
			.filter(Objects::nonNull)
			.flatMap(Arrays::stream)
			.filter(option -> option != null && option.hashCode() == number)
			.findFirst().orElse(null);
	}

	/**
	 * Collects all changed left-clicks, sorted by source and name, and passes them to the callback on the EDT.
	 */
	void getChangedClicks(Consumer<List<ChangedClick>> callback)
	{
		clientThread.invoke(() ->
		{
			// Item definitions are not available while the client is still starting
			if (client.getGameState().ordinal() < GameState.LOGIN_SCREEN.ordinal())
			{
				return false;
			}

			final List<ChangedClick> clicks = collectChangedClicks();
			SwingUtilities.invokeLater(() -> callback.accept(clicks));
			return true;
		});
	}

	private List<ChangedClick> collectChangedClicks()
	{
		boolean swapperActive = isSwapperActive();
		Set<Integer> dropListItems = menuEntrySwapService.getActiveItemIds();
		List<ChangedClick> clicks = new ArrayList<>();

		for (int itemId : dropListItems)
		{
			ItemComposition item = itemManager.getItemComposition(itemId);
			// Items that something else decides on are listed there instead
			if (isDropped(item) && !seenOptions.containsKey(itemId) && getExpectedOption(item, swapperActive).equals(DROP))
			{
				clicks.add(createClick(ChangedClick.Source.DROP_LISTS, item, DROP, false));
			}
		}

		if (swapperActive)
		{
			String prefix = SWAPPER_CONFIG_GROUP + "." + SWAPPER_ITEM_PREFIX;
			for (String key : configManager.getConfigurationKeys(prefix))
			{
				int itemId = Integer.parseInt(key.substring(prefix.length()));
				ItemComposition item = itemManager.getItemComposition(itemId);
				String option = getSwapperOption(item);
				if (option != null)
				{
					boolean overridesDrop = !option.equals(DROP)
						&& dropListItems.stream().anyMatch(id -> ItemVariationMapping.map(id) == itemId);
					clicks.add(createClick(ChangedClick.Source.MENU_ENTRY_SWAPPER, item, option, overridesDrop));
				}
			}
		}

		seenOptions.forEach((itemId, option) ->
		{
			ItemComposition item = itemManager.getItemComposition(itemId);
			// The settings may have changed since, and explain it by now
			if (!option.equals(getExpectedOption(item, swapperActive)))
			{
				clicks.add(createClick(ChangedClick.Source.OTHER, item, option, isDropped(item) && !option.equals(DROP)));
			}
		});

		clicks.sort(Comparator.comparing(ChangedClick::getSource).thenComparing(ChangedClick::getName));
		return clicks;
	}

	private static ChangedClick createClick(ChangedClick.Source source, ItemComposition item, String option, boolean overridesDrop)
	{
		return new ChangedClick(source, item.getId(), item.getName(), getOriginalOption(item), option, overridesDrop);
	}
}

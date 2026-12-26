package com.droplists;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import javax.inject.Inject;
import javax.inject.Singleton;
import javax.swing.SwingUtilities;
import lombok.EqualsAndHashCode;
import lombok.Setter;
import lombok.Value;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.ItemComposition;
import net.runelite.api.KeyCode;
import net.runelite.api.MenuAction;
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
import net.runelite.client.plugins.Plugin;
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

	@Value
	static class OverrideInfo
	{
		ChangedClick.Source source;
		String option;
	}

	/** Snapshot of active left-click overrides (MES or other plugins) for O(1) EDT lookups. */
	@EqualsAndHashCode
	static final class Overrides
	{
		static final Overrides EMPTY = new Overrides(Collections.emptyMap(), Collections.emptyMap());

		private final Map<Integer, OverrideInfo> byVariationId;
		private final Map<Integer, OverrideInfo> byExactItemId;

		Overrides(Map<Integer, OverrideInfo> byVariationId, Map<Integer, OverrideInfo> byExactItemId)
		{
			this.byVariationId = byVariationId;
			this.byExactItemId = byExactItemId;
		}

		OverrideInfo find(int itemId)
		{
			if (byExactItemId.isEmpty() && byVariationId.isEmpty())
			{
				return null;
			}
			OverrideInfo exact = byExactItemId.get(itemId);
			if (exact != null)
			{
				return exact;
			}
			return byVariationId.isEmpty() ? null : byVariationId.get(ItemVariationMapping.map(itemId));
		}
	}

	private static final class ItemMeta
	{
		final int id;
		final String name;
		final String originalOption;
		final boolean droppable;

		ItemMeta(int id, String name, String originalOption, boolean droppable)
		{
			this.id = id;
			this.name = name;
			this.originalOption = originalOption;
			this.droppable = droppable;
		}
	}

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
	private final Map<Integer, ItemMeta> itemMetaCache = new HashMap<>();
	private int lastItemId = -1;
	private String lastRawOption;
	private Plugin swapperPlugin;
	private boolean swapperLookedUp;
	private volatile Boolean swapperLeftClickEnabled;

	static boolean isRelevantSwapperKey(String key)
	{
		return key != null && (SWAPPER_ENABLED_KEY.equals(key) || key.startsWith(SWAPPER_ITEM_PREFIX));
	}

	void invalidateSwapperConfig()
	{
		swapperLeftClickEnabled = null;
	}

	/** Must be called on the client thread when item definitions may have changed. */
	void clearItems()
	{
		itemMetaCache.clear();
	}

	/** Forgets what was seen, as it may no longer be true. Safe to call from any thread. */
	void clear()
	{
		swapperLeftClickEnabled = null;
		clientThread.invoke(() ->
		{
			lastItemId = -1;
			lastRawOption = null;
			swapperPlugin = null;
			swapperLookedUp = false;
			itemMetaCache.clear();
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
		MenuAction type = leftClick.getType();
		if (type != null && !isInventoryLeftClickAction(type))
		{
			return;
		}

		Widget widget = leftClick.getWidget();
		if (widget == null || widget.getItemId() <= 0
			|| WidgetUtil.componentToInterface(widget.getId()) != InterfaceID.INVENTORY)
		{
			return;
		}

		int itemId = widget.getItemId();
		String rawOption = leftClick.getOption();
		if (rawOption == null)
		{
			return;
		}
		if (itemId == lastItemId && rawOption.equals(lastRawOption))
		{
			return;
		}
		lastItemId = itemId;
		lastRawOption = rawOption;

		String option = rawOption.indexOf('<') == -1 ? rawOption : Text.removeTags(rawOption);

		boolean expected = option.equals(getExpectedOption(itemId, isSwapperActive()));
		String before = expected ? seenOptions.remove(itemId) : seenOptions.put(itemId, option);
		if (!Objects.equals(before, expected ? null : option))
		{
			changeListener.run();
		}
	}

	private static boolean isInventoryLeftClickAction(MenuAction type)
	{
		switch (type)
		{
			case CC_OP:
			case CC_OP_LOW_PRIORITY:
			case WIDGET_TARGET:
			case WIDGET_FIRST_OPTION:
			case WIDGET_SECOND_OPTION:
			case WIDGET_THIRD_OPTION:
			case WIDGET_FOURTH_OPTION:
			case WIDGET_FIFTH_OPTION:
			case ITEM_FIRST_OPTION:
			case ITEM_SECOND_OPTION:
			case ITEM_THIRD_OPTION:
			case ITEM_FOURTH_OPTION:
			case ITEM_FIFTH_OPTION:
			case ITEM_USE:
			case EXAMINE_ITEM:
			case RUNELITE:
			case RUNELITE_WIDGET:
			case RUNELITE_HIGH_PRIORITY:
			case RUNELITE_LOW_PRIORITY:
				return true;
			default:
				return false;
		}
	}

	private ItemMeta getItemMeta(int itemId)
	{
		ItemMeta meta = itemMetaCache.get(itemId);
		if (meta == null)
		{
			ItemComposition item = itemManager.getItemComposition(itemId);
			meta = new ItemMeta(item.getId(), item.getMembersName(), getOriginalOption(item),
				DropListsOverlay.hasDropAction(item.getInventoryActions()));
			itemMetaCache.put(itemId, meta);
		}
		return meta;
	}

	/** Returns the left-click option an item should have going by the settings. */
	private String getExpectedOption(int itemId, boolean swapperActive)
	{
		// Runs after Drop Lists, so it has the last word
		if (swapperActive)
		{
			String option = getSwapperOption(itemId);
			if (option != null)
			{
				return option;
			}
		}
		ItemMeta meta = getItemMeta(itemId);
		return menuEntrySwapService.isActive(itemId) && meta.droppable ? DROP : meta.originalOption;
	}

	/** The game puts the first of an item's first three options above Use. */
	private static String getOriginalOption(ItemComposition item)
	{
		String[] actions = item.getInventoryActions();
		if (actions != null)
		{
			int limit = Math.min(3, actions.length);
			for (int i = 0; i < limit; i++)
			{
				String action = actions[i];
				if (action != null && !action.isEmpty())
				{
					return action;
				}
			}
		}
		return USE;
	}

	private boolean isSwapperActive()
	{
		Boolean enabled = this.swapperLeftClickEnabled;
		if (enabled == null)
		{
			enabled = !"false".equals(configManager.getConfiguration(SWAPPER_CONFIG_GROUP, SWAPPER_ENABLED_KEY));
			this.swapperLeftClickEnabled = enabled;
		}
		if (!enabled)
		{
			return false;
		}

		Plugin swapper = this.swapperPlugin;
		if (!swapperLookedUp)
		{
			swapperLookedUp = true;
			for (Plugin plugin : pluginManager.getPlugins())
			{
				if (SWAPPER_NAME.equals(plugin.getName()))
				{
					swapper = plugin;
					this.swapperPlugin = plugin;
					break;
				}
			}
		}
		return swapper != null && pluginManager.isPluginActive(swapper);
	}

	/** Returns the left-click option set for an item in Menu Entry Swapper, or null. */
	private String getSwapperOption(int itemId)
	{
		// One item stands for all its variations
		String config = configManager.getConfiguration(SWAPPER_CONFIG_GROUP,
			SWAPPER_ITEM_PREFIX + ItemVariationMapping.map(itemId));
		if (config == null || config.isEmpty())
		{
			return null;
		}

		return resolveSwapperOption(itemManager.getItemComposition(itemId), config);
	}

	private static String resolveSwapperOption(ItemComposition item, String config)
	{
		int number;
		try
		{
			number = Integer.parseInt(config);
		}
		catch (NumberFormatException ex)
		{
			return null;
		}
		if (number == -1)
		{
			return USE;
		}

		String[] options = item.getInventoryActions();
		if (options != null && number >= 0 && number < options.length)
		{
			return options[number];
		}

		// Options in a submenu are saved as the hash code of their text
		String[][] submenus = item.getSubops();
		if (submenus != null)
		{
			for (String[] submenu : submenus)
			{
				if (submenu == null)
				{
					continue;
				}
				for (String option : submenu)
				{
					if (option != null && option.hashCode() == number)
					{
						return option;
					}
				}
			}
		}
		return null;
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

	/**
	 * Collects active left-click overrides (non-Drop swaps from MES or other plugins) and passes
	 * them to the callback on the EDT.
	 */
	void getOverrides(Consumer<Overrides> callback)
	{
		clientThread.invoke(() ->
		{
			if (client.getGameState().ordinal() < GameState.LOGIN_SCREEN.ordinal())
			{
				return false;
			}

			final Overrides overrides = collectOverrides();
			SwingUtilities.invokeLater(() -> callback.accept(overrides));
			return true;
		});
	}

	private Overrides collectOverrides()
	{
		boolean swapperActive = isSwapperActive();
		Map<Integer, OverrideInfo> byVariationId = Collections.emptyMap();
		Map<Integer, OverrideInfo> byExactItemId = Collections.emptyMap();

		if (swapperActive)
		{
			String prefix = SWAPPER_CONFIG_GROUP + "." + SWAPPER_ITEM_PREFIX;
			List<String> keys = configManager.getConfigurationKeys(prefix);
			if (!keys.isEmpty())
			{
				Map<Integer, OverrideInfo> map = new HashMap<>(keys.size() * 4 / 3 + 1);
				for (String key : keys)
				{
					int itemId;
					try
					{
						itemId = Integer.parseInt(key.substring(prefix.length()));
					}
					catch (NumberFormatException ex)
					{
						continue;
					}
					String cfg = configManager.getConfiguration(SWAPPER_CONFIG_GROUP, SWAPPER_ITEM_PREFIX + itemId);
					if (cfg == null || cfg.isEmpty())
					{
						continue;
					}
					String option = resolveSwapperOption(itemManager.getItemComposition(itemId), cfg);
					if (option != null && !DROP.equals(option))
					{
						map.put(itemId, new OverrideInfo(ChangedClick.Source.MENU_ENTRY_SWAPPER, option));
					}
				}
				if (!map.isEmpty())
				{
					byVariationId = map;
				}
			}
		}

		if (!seenOptions.isEmpty())
		{
			Map<Integer, OverrideInfo> map = new HashMap<>(seenOptions.size() * 4 / 3 + 1);
			for (Map.Entry<Integer, String> entry : seenOptions.entrySet())
			{
				int itemId = entry.getKey();
				String option = entry.getValue();
				if (!DROP.equals(option) && !option.equals(getExpectedOption(itemId, swapperActive)))
				{
					map.put(itemId, new OverrideInfo(ChangedClick.Source.OTHER, option));
				}
			}
			if (!map.isEmpty())
			{
				byExactItemId = map;
			}
		}

		return byVariationId.isEmpty() && byExactItemId.isEmpty()
			? Overrides.EMPTY
			: new Overrides(byVariationId, byExactItemId);
	}

	private List<ChangedClick> collectChangedClicks()
	{
		boolean swapperActive = isSwapperActive();
		Set<Integer> dropListItems = menuEntrySwapService.getActiveItemIds();
		List<ChangedClick> clicks = new ArrayList<>();

		// Collect MES item keys once so drop-list items only query MES config when present.
		Map<Integer, String> swapperConfigs = null;
		if (swapperActive)
		{
			String prefix = SWAPPER_CONFIG_GROUP + "." + SWAPPER_ITEM_PREFIX;
			List<String> keys = configManager.getConfigurationKeys(prefix);
			if (!keys.isEmpty())
			{
				swapperConfigs = new HashMap<>(keys.size() * 4 / 3 + 1);
				for (String key : keys)
				{
					int itemId;
					try
					{
						itemId = Integer.parseInt(key.substring(prefix.length()));
					}
					catch (NumberFormatException ex)
					{
						continue;
					}
					String cfg = configManager.getConfiguration(SWAPPER_CONFIG_GROUP, SWAPPER_ITEM_PREFIX + itemId);
					if (cfg != null && !cfg.isEmpty())
					{
						swapperConfigs.put(itemId, cfg);
					}
				}
			}
		}

		Set<Integer> mappedDropListItems = swapperConfigs != null && !dropListItems.isEmpty()
			? new HashSet<>(dropListItems.size() * 4 / 3 + 1)
			: null;

		for (int itemId : dropListItems)
		{
			int mappedId = mappedDropListItems != null ? ItemVariationMapping.map(itemId) : itemId;
			if (mappedDropListItems != null)
			{
				mappedDropListItems.add(mappedId);
			}

			if (seenOptions.containsKey(itemId))
			{
				continue;
			}

			ItemMeta meta = getItemMeta(itemId);
			if (!meta.droppable)
			{
				continue;
			}

			// Items that something else decides on are listed there instead
			String swapperCfg = swapperConfigs != null ? swapperConfigs.get(mappedId) : null;
			if (swapperCfg != null)
			{
				String swapperOption = resolveSwapperOption(itemManager.getItemComposition(itemId), swapperCfg);
				if (swapperOption != null && !DROP.equals(swapperOption))
				{
					continue;
				}
			}
			clicks.add(createClick(ChangedClick.Source.DROP_LISTS, meta, DROP, false));
		}

		if (swapperConfigs != null)
		{
			for (Map.Entry<Integer, String> entry : swapperConfigs.entrySet())
			{
				int itemId = entry.getKey();
				ItemComposition item = itemManager.getItemComposition(itemId);
				String option = resolveSwapperOption(item, entry.getValue());
				if (option != null)
				{
					boolean overridesDrop = !option.equals(DROP)
						&& mappedDropListItems != null
						&& mappedDropListItems.contains(itemId);
					ItemMeta meta = itemMetaCache.computeIfAbsent(itemId,
						id -> new ItemMeta(item.getId(), item.getMembersName(), getOriginalOption(item),
							DropListsOverlay.hasDropAction(item.getInventoryActions())));
					clicks.add(createClick(ChangedClick.Source.MENU_ENTRY_SWAPPER, meta, option, overridesDrop));
				}
			}
		}

		seenOptions.forEach((itemId, option) ->
		{
			// The settings may have changed since, and explain it by now
			if (!option.equals(getExpectedOption(itemId, swapperActive)))
			{
				ItemMeta meta = getItemMeta(itemId);
				boolean overridesDrop = menuEntrySwapService.isActive(itemId) && meta.droppable && !option.equals(DROP);
				clicks.add(createClick(ChangedClick.Source.OTHER, meta, option, overridesDrop));
			}
		});

		clicks.sort(Comparator.comparing(ChangedClick::getSource).thenComparing(ChangedClick::getName));
		return clicks;
	}

	private static ChangedClick createClick(ChangedClick.Source source, ItemMeta meta, String option, boolean overridesDrop)
	{
		return new ChangedClick(source, meta.id, meta.name, meta.originalOption, option, overridesDrop);
	}
}

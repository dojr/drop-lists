package com.droplists;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.inject.Inject;
import javax.inject.Singleton;
import javax.swing.SwingUtilities;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.gameval.InventoryID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.game.ItemManager;
import net.runelite.http.api.item.ItemPrice;

/**
 * Finds items by name and looks up what there is to know about them. Unless noted otherwise,
 * called on the EDT and calls back on the EDT.
 */
@Singleton
class ItemLookup
{
	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private ItemManager itemManager;

	@Inject
	private ItemNames itemNames;

	@Inject
	private DropListsConfig config;

	/**
	 * Returns the names containing the text with an item id to show for each, best matches first.
	 */
	Map<String, Integer> search(String text)
	{
		String query = text.toLowerCase();
		Map<String, Integer> matches = findNames(name -> name.contains(query));

		// The names are already sorted, so this only moves better matches to the front
		List<String> names = new ArrayList<>(matches.keySet());
		names.sort(Comparator.comparingInt(name ->
		{
			String lower = name.toLowerCase();
			return lower.equals(query) ? 0 : lower.startsWith(query) ? 1 : 2;
		}));

		Map<String, Integer> sorted = new LinkedHashMap<>();
		names.forEach(name -> sorted.put(name, matches.get(name)));
		return sorted;
	}

	/**
	 * Returns the names matching any of the patterns, with an item id to show for each.
	 */
	Map<String, Integer> searchPatterns(Collection<String> patterns)
	{
		return findNames(patterns.stream().map(ItemLookup::toMatcher).reduce(name -> false, Predicate::or));
	}

	/**
	 * Matches lower case names against a pattern in which * stands for any text.
	 */
	static Predicate<String> toMatcher(String pattern)
	{
		String lower = pattern.toLowerCase();
		if (!lower.contains("*"))
		{
			return lower::equals;
		}
		return Pattern.compile(Arrays.stream(lower.split("\\*", -1)).map(Pattern::quote).collect(Collectors.joining(".*")))
			.asMatchPredicate();
	}

	private Map<String, Integer> findNames(Predicate<String> matches)
	{
		Map<String, Integer> found = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		itemNames.search(matches).forEach((name, itemIds) -> found.put(name, itemIds.get(0)));
		// Also knows tradeable items that are newer than the bundled list
		for (ItemPrice itemPrice : itemManager.search(""))
		{
			if (matches.test(itemPrice.getName().toLowerCase()))
			{
				found.put(itemPrice.getName(), itemPrice.getId());
			}
		}
		return found;
	}

	/**
	 * Finds the items with exactly these names, ignoring case. Names without a match are left out.
	 */
	void findItems(Collection<String> names, Consumer<Map<String, List<Integer>>> callback)
	{
		// Search the big lists here to keep the work on the client thread small
		final Map<String, List<Integer>> found = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		for (String name : names)
		{
			List<Integer> itemIds = itemNames.find(name);
			if (!itemIds.isEmpty())
			{
				found.put(name, itemIds);
			}
		}

		final Set<String> wanted = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
		wanted.addAll(names);
		final Map<String, Set<Integer>> tradeable = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		for (ItemPrice itemPrice : itemManager.search(""))
		{
			if (wanted.contains(itemPrice.getName()))
			{
				tradeable.computeIfAbsent(itemPrice.getName(), n -> new TreeSet<>()).add(itemPrice.getId());
			}
		}

		clientThread.invoke(() ->
		{
			// The bundled list has every item with the name, some of which players never get. Use it
			// only for items that are neither tradeable nor held.
			final Map<String, Set<Integer>> better = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
			tradeable.forEach((name, itemIds) ->
				better.put(name, itemIds.stream().map(itemManager::canonicalize).collect(Collectors.toCollection(TreeSet::new))));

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
					if (name != null && wanted.contains(name))
					{
						better.computeIfAbsent(name, n -> new TreeSet<>()).add(itemId);
					}
				}
			}
			better.forEach((name, itemIds) -> found.put(name, List.copyOf(itemIds)));

			SwingUtilities.invokeLater(() -> callback.accept(found));
		});
	}

	/**
	 * Loads what there is to show about the items.
	 */
	void describe(Collection<Integer> itemIds, Consumer<List<ListedItem>> callback)
	{
		clientThread.invoke(() ->
		{
			// Item definitions are not available while the client is still starting
			if (client.getGameState().ordinal() < GameState.LOGIN_SCREEN.ordinal())
			{
				return false;
			}

			final List<ListedItem> items = new ArrayList<>();
			for (int itemId : itemIds)
			{
				String name = itemManager.getItemComposition(itemId).getName();
				items.add(new ListedItem(itemId, name == null || name.equals("null") ? "Unknown item " + itemId : name,
					getItemValue(itemId)));
			}

			SwingUtilities.invokeLater(() -> callback.accept(items));
			return true;
		});
	}

	/** Must be called on the client thread. */
	long getItemValue(int itemId)
	{
		return Math.max(itemManager.getItemPrice(itemId), itemManager.getItemComposition(itemId).getHaPrice());
	}

	/** Whether to warn about an item or stack of this value. */
	boolean isValuable(long value)
	{
		int warning = config.valueWarning();
		return warning > 0 && value >= warning;
	}
}

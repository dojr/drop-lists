package com.droplists;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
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
import lombok.Value;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Item;
import net.runelite.api.ItemComposition;
import net.runelite.api.ItemContainer;
import net.runelite.api.gameval.InventoryID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.game.ItemManager;
import net.runelite.client.util.QuantityFormatter;
import net.runelite.http.api.item.ItemPrice;

/**
 * Finds items by name and looks up what there is to know about them. Unless noted otherwise,
 * called on the EDT and calls back on the EDT.
 */
@Singleton
class ItemLookup
{
	private static final int MAX_REPORTED_NAMES = 5;

	@Value
	static class FindResult
	{
		Map<String, List<Integer>> allowed;
		Set<String> blockedByValue;
		Set<String> unknown;

		List<Integer> getAllowedItemIds()
		{
			Set<Integer> ids = new LinkedHashSet<>();
			for (List<Integer> group : allowed.values())
			{
				ids.addAll(group);
			}
			return new ArrayList<>(ids);
		}
	}

	@Value
	static class FilterResult
	{
		List<Integer> allowedIds;
		Set<String> blockedNames;
	}

	private static final class SearchResult
	{
		final String name;
		final int id;

		SearchResult(String name, int id)
		{
			this.name = name;
			this.id = id;
		}
	}

	private static final Comparator<SearchResult> RESULT_ORDER =
		(a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.name, b.name);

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
		String query = text.toLowerCase(Locale.ROOT);
		List<ItemPrice> tradeable = itemManager.search(text);
		Map<String, ItemPrice> tradeableByLower = null;
		if (!tradeable.isEmpty())
		{
			tradeableByLower = new HashMap<>(tradeable.size() * 4 / 3 + 1);
			for (ItemPrice itemPrice : tradeable)
			{
				String name = itemPrice.getName();
				if (name != null)
				{
					tradeableByLower.put(name.toLowerCase(Locale.ROOT), itemPrice);
				}
			}
		}

		// ItemNames.getEntries() is already sorted case-insensitively, so bucketing into
		// exact / prefix / other avoids TreeMap construction and sorting altogether.
		SearchResult exact = null;
		List<SearchResult> prefixes = new ArrayList<>();
		List<SearchResult> others = new ArrayList<>();

		for (ItemNames.NameEntry entry : itemNames.getEntries())
		{
			if (!entry.lowerName.contains(query))
			{
				continue;
			}

			ItemPrice override = tradeableByLower != null ? tradeableByLower.remove(entry.lowerName) : null;
			String displayName = override != null ? override.getName() : entry.name;
			int id = override != null ? override.getId() : entry.firstId;
			SearchResult result = new SearchResult(displayName, id);

			if (entry.lowerName.equals(query))
			{
				exact = result;
			}
			else if (entry.lowerName.startsWith(query))
			{
				prefixes.add(result);
			}
			else
			{
				others.add(result);
			}
		}

		// Merge any tradeable items newer than the bundled list
		if (tradeableByLower != null && !tradeableByLower.isEmpty())
		{
			boolean addedPrefix = false;
			boolean addedOther = false;
			for (Map.Entry<String, ItemPrice> entry : tradeableByLower.entrySet())
			{
				String lower = entry.getKey();
				ItemPrice itemPrice = entry.getValue();
				SearchResult result = new SearchResult(itemPrice.getName(), itemPrice.getId());
				if (lower.equals(query))
				{
					exact = result;
				}
				else if (lower.startsWith(query))
				{
					prefixes.add(result);
					addedPrefix = true;
				}
				else
				{
					others.add(result);
					addedOther = true;
				}
			}
			if (addedPrefix)
			{
				prefixes.sort(RESULT_ORDER);
			}
			if (addedOther)
			{
				others.sort(RESULT_ORDER);
			}
		}

		int total = (exact != null ? 1 : 0) + prefixes.size() + others.size();
		Map<String, Integer> sorted = new LinkedHashMap<>(total * 4 / 3 + 1);
		if (exact != null)
		{
			sorted.put(exact.name, exact.id);
		}
		for (SearchResult r : prefixes)
		{
			sorted.put(r.name, r.id);
		}
		for (SearchResult r : others)
		{
			sorted.put(r.name, r.id);
		}
		return sorted;
	}

	/**
	 * Returns the names matching any of the patterns, with an item id to show for each.
	 */
	Map<String, Integer> searchPatterns(Collection<String> patterns)
	{
		Set<String> exactLower = new HashSet<>();
		List<Predicate<String>> wildcardMatchers = new ArrayList<>();
		String singleWildcardPattern = null;

		for (String pattern : patterns)
		{
			String lower = pattern.toLowerCase(Locale.ROOT);
			if (lower.indexOf('*') < 0)
			{
				exactLower.add(lower);
			}
			else
			{
				wildcardMatchers.add(toMatcher(lower));
				singleWildcardPattern = lower;
			}
		}

		Map<String, Integer> found = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

		// O(1) lookup for exact names in the bundled list
		for (String lower : exactLower)
		{
			ItemNames.NameEntry entry = itemNames.findEntry(lower);
			if (entry != null)
			{
				found.put(entry.name, entry.firstId);
			}
		}

		// Only scan all bundled names when at least one wildcard is present
		if (!wildcardMatchers.isEmpty())
		{
			for (ItemNames.NameEntry entry : itemNames.getEntries())
			{
				if (matchesAny(entry.lowerName, wildcardMatchers))
				{
					found.put(entry.name, entry.firstId);
				}
			}
		}

		// Narrow the tradeable price search when possible instead of scanning all ~4,000 items
		String priceQuery;
		if (wildcardMatchers.isEmpty() && exactLower.size() == 1)
		{
			priceQuery = exactLower.iterator().next();
		}
		else if (exactLower.isEmpty() && wildcardMatchers.size() == 1)
		{
			priceQuery = longestLiteralSegment(singleWildcardPattern);
		}
		else
		{
			priceQuery = "";
		}

		for (ItemPrice itemPrice : itemManager.search(priceQuery))
		{
			String name = itemPrice.getName();
			if (name == null)
			{
				continue;
			}
			String lower = name.toLowerCase(Locale.ROOT);
			if (exactLower.contains(lower) || (!wildcardMatchers.isEmpty() && matchesAny(lower, wildcardMatchers)))
			{
				found.put(name, itemPrice.getId());
			}
		}
		return found;
	}

	private static boolean matchesAny(String lower, List<Predicate<String>> matchers)
	{
		for (Predicate<String> matcher : matchers)
		{
			if (matcher.test(lower))
			{
				return true;
			}
		}
		return false;
	}

	private static String longestLiteralSegment(String lowerPattern)
	{
		String best = "";
		int start = 0;
		while (start <= lowerPattern.length())
		{
			int star = lowerPattern.indexOf('*', start);
			int end = star < 0 ? lowerPattern.length() : star;
			if (end - start > best.length())
			{
				best = lowerPattern.substring(start, end);
			}
			if (star < 0)
			{
				break;
			}
			start = star + 1;
		}
		return best;
	}

	/**
	 * Matches lower case names against a pattern in which * stands for any text.
	 */
	static Predicate<String> toMatcher(String pattern)
	{
		String lower = pattern.toLowerCase(Locale.ROOT);
		if (!lower.contains("*"))
		{
			return lower::equals;
		}
		return Pattern.compile(Arrays.stream(lower.split("\\*", -1)).map(Pattern::quote).collect(Collectors.joining(".*")))
			.asMatchPredicate();
	}

	/** Splits a comma-separated list of item names or patterns into trimmed non-empty entries. */
	static List<String> splitNames(String text)
	{
		if (text == null || text.isEmpty())
		{
			return List.of();
		}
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

	/**
	 * Combines matched pattern names with any unmatched tokens so they can still be checked
	 * against the player's inventory and reported if unknown.
	 */
	static Set<String> collectLookupNames(List<String> typed, Map<String, Integer> matched)
	{
		Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
		names.addAll(matched.keySet());
		List<String> lowerResults = new ArrayList<>(matched.size());
		for (String key : matched.keySet())
		{
			lowerResults.add(key.toLowerCase(Locale.ROOT));
		}
		for (String token : typed)
		{
			Predicate<String> matcher = toMatcher(token);
			boolean anyMatch = false;
			for (String lower : lowerResults)
			{
				if (matcher.test(lower))
				{
					anyMatch = true;
					break;
				}
			}
			if (!anyMatch)
			{
				names.add(token);
			}
		}
		return names;
	}

	/**
	 * Finds the items with exactly these names, ignoring case. Matched items at or above the
	 * value threshold are separated into {@link FindResult#getBlockedByValue()}.
	 */
	void findItems(Collection<String> names, Consumer<FindResult> callback)
	{
		// Search the big lists here to keep the work on the client thread small
		final Map<String, List<Integer>> found = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		for (String name : names)
		{
			ItemNames.NameEntry entry = itemNames.findEntry(name.toLowerCase(Locale.ROOT));
			if (entry != null)
			{
				found.put(entry.name, entry.ids);
			}
		}

		final Set<String> wanted = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
		wanted.addAll(names);
		final Map<String, Set<Integer>> tradeable = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		String priceQuery = names.size() == 1 ? names.iterator().next() : "";
		for (ItemPrice itemPrice : itemManager.search(priceQuery))
		{
			String name = itemPrice.getName();
			if (name != null && wanted.contains(name))
			{
				tradeable.computeIfAbsent(name, n -> new TreeSet<>()).add(itemPrice.getId());
			}
		}

		clientThread.invoke(() ->
		{
			// Item definitions are not available while the client is still starting
			if (client.getGameState().ordinal() < GameState.LOGIN_SCREEN.ordinal())
			{
				return false;
			}

			// The bundled list has every item with the name, some of which players never get. Use it
			// only for items that are neither tradeable nor held.
			final Map<String, Set<Integer>> better = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
			tradeable.forEach((name, itemIds) ->
			{
				Set<Integer> canonical = new TreeSet<>();
				for (int id : itemIds)
				{
					canonical.add(itemManager.canonicalize(id));
				}
				better.put(name, canonical);
			});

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
					String name = itemManager.getItemComposition(itemId).getMembersName();
					if (name != null && wanted.contains(name))
					{
						better.computeIfAbsent(name, n -> new TreeSet<>()).add(itemId);
					}
				}
			}
			better.forEach((name, itemIds) -> found.put(name, List.copyOf(itemIds)));

			Map<String, List<Integer>> allowed = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
			Set<String> blockedByValue = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
			boolean checkValue = hasValueThreshold();
			for (Map.Entry<String, List<Integer>> entry : found.entrySet())
			{
				boolean blocked = false;
				if (checkValue)
				{
					for (int itemId : entry.getValue())
					{
						if (isValuable(getItemValue(itemId)))
						{
							blocked = true;
							break;
						}
					}
				}
				if (blocked)
				{
					blockedByValue.add(entry.getKey());
				}
				else
				{
					allowed.put(entry.getKey(), entry.getValue());
				}
			}

			Set<String> unknown = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
			unknown.addAll(names);
			unknown.removeAll(found.keySet());

			FindResult result = new FindResult(allowed, blockedByValue, unknown);
			SwingUtilities.invokeLater(() -> callback.accept(result));
			return true;
		});
	}

	/**
	 * Loads the values of the given item ids on the client thread.
	 */
	void getValues(Collection<Integer> itemIds, Consumer<Map<Integer, Long>> callback)
	{
		if (itemIds.isEmpty())
		{
			callback.accept(Collections.emptyMap());
			return;
		}

		final List<Integer> ids = List.copyOf(itemIds);
		clientThread.invoke(() ->
		{
			if (client.getGameState().ordinal() < GameState.LOGIN_SCREEN.ordinal())
			{
				return false;
			}

			Map<Integer, Long> values = new HashMap<>(ids.size() * 4 / 3 + 1);
			for (int itemId : ids)
			{
				values.put(itemId, getItemValue(itemId));
			}
			SwingUtilities.invokeLater(() -> callback.accept(values));
			return true;
		});
	}

	/**
	 * Filters item ids against the value threshold, returning allowed ids and the names of blocked items.
	 */
	void filterByValue(Collection<Integer> itemIds, Consumer<FilterResult> callback)
	{
		if (itemIds.isEmpty() || !hasValueThreshold())
		{
			callback.accept(new FilterResult(new ArrayList<>(itemIds), Collections.emptySet()));
			return;
		}

		final List<Integer> ids = List.copyOf(itemIds);
		clientThread.invoke(() ->
		{
			if (client.getGameState().ordinal() < GameState.LOGIN_SCREEN.ordinal())
			{
				return false;
			}

			List<Integer> allowed = new ArrayList<>(ids.size());
			Set<String> blocked = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
			for (int itemId : ids)
			{
				ItemComposition composition = itemManager.getItemComposition(itemId);
				if (isValuable(getItemValue(composition)))
				{
					String name = composition.getMembersName();
					blocked.add(name == null || name.equals("null") ? "Unknown item " + itemId : name);
				}
				else
				{
					allowed.add(itemId);
				}
			}

			FilterResult result = new FilterResult(allowed, blocked);
			SwingUtilities.invokeLater(() -> callback.accept(result));
			return true;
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

			final List<ListedItem> items = new ArrayList<>(itemIds.size());
			for (int itemId : itemIds)
			{
				ItemComposition composition = itemManager.getItemComposition(itemId);
				String name = composition.getMembersName();
				items.add(new ListedItem(itemId, name == null || name.equals("null") ? "Unknown item " + itemId : name,
					getItemValue(composition), !isNoted(composition) && composition.getLinkedNoteId() != -1));
			}

			SwingUtilities.invokeLater(() -> callback.accept(items));
			return true;
		});
	}

	static boolean isNoted(ItemComposition composition)
	{
		return composition.getNote() != -1;
	}

	/** Must be called on the client thread. */
	long getItemValue(int itemId)
	{
		return getItemValue(itemManager.getItemComposition(itemId));
	}

	/** Must be called on the client thread. */
	long getItemValue(ItemComposition composition)
	{
		return Math.max(itemManager.getItemPrice(composition.getId()), composition.getHaPrice());
	}

	boolean hasValueThreshold()
	{
		return config.valueWarning() > 0;
	}

	int getValueThreshold()
	{
		return config.valueWarning();
	}

	/** Whether to warn about or block an item or stack of this value. */
	boolean isValuable(long value)
	{
		int warning = config.valueWarning();
		return warning > 0 && value >= warning;
	}

	String describeNotAdded(Set<String> blockedByValue, Set<String> unknown)
	{
		if (blockedByValue.isEmpty())
		{
			return "Not added, no item is called: " + summarizeNames(unknown)
				+ ". Check the spelling, or right-click the item in your inventory.";
		}

		String valueReason = "Not added, at or above the "
			+ QuantityFormatter.formatNumber(config.valueWarning())
			+ " gp value threshold: " + summarizeNames(blockedByValue) + ".";
		if (unknown.isEmpty())
		{
			return valueReason;
		}
		return valueReason + " No item is called: " + summarizeNames(unknown) + ".";
	}

	private static String summarizeNames(Set<String> names)
	{
		String joined = names.stream().limit(MAX_REPORTED_NAMES).collect(Collectors.joining(", "));
		if (names.size() > MAX_REPORTED_NAMES)
		{
			joined += " and " + (names.size() - MAX_REPORTED_NAMES) + " more";
		}
		return joined;
	}
}

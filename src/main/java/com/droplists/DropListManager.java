package com.droplists;

import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;
import com.google.gson.reflect.TypeToken;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.config.ConfigManager;

@Slf4j
@Singleton
class DropListManager
{
	private static final Type LIST_TYPE = new TypeToken<List<DropList>>() {}.getType();

	@Inject
	private ConfigManager configManager;

	@Inject
	private Gson gson;

	@Inject
	private MenuEntrySwapService menuEntrySwapService;

	@Inject
	private DropListsConfig config;

	// Only touched on the Swing EDT. Other threads must use the snapshot.
	@Getter
	private final List<DropList> lists = new ArrayList<>();

	// Copies of the lists that are never changed. Safe to use from any thread.
	@Getter
	private volatile List<DropList> snapshot = List.of();

	// The profile the lists were loaded from
	private long profileId;

	void load()
	{
		profileId = configManager.getProfile().getId();
		lists.clear();
		String json = configManager.getConfiguration(DropListsConfig.CONFIG_GROUP, DropListsConfig.LISTS_KEY);
		if (json != null && !json.isEmpty())
		{
			try
			{
				List<DropList> loaded = gson.fromJson(json, LIST_TYPE);
				if (loaded != null)
				{
					lists.addAll(loaded);
					// Lists imported by older versions can contain nulls
					lists.forEach(list ->
					{
						list.setItemIds(cleanItems(list.getItemIds()));
						list.setNotedItemIds(cleanNoted(list.getNotedItemIds(), list.getItemIds()));
					});
				}
			}
			catch (JsonSyntaxException ex)
			{
				log.warn("Failed to parse saved drop lists", ex);
			}
		}

		publishLists();
	}

	/** Must be called after every change to the lists. */
	private void save()
	{
		if (configManager.getProfile().getId() != profileId)
		{
			// The profile was just switched and its lists are about to be loaded. Do not overwrite them.
			return;
		}

		configManager.setConfiguration(DropListsConfig.CONFIG_GROUP, DropListsConfig.LISTS_KEY, gson.toJson(lists));
		publishLists();
	}

	DropList createList(String name)
	{
		DropList list = new DropList(UUID.randomUUID().toString(), name, new ArrayList<>(), new LinkedHashSet<>(), true);
		lists.add(list);
		save();
		return list;
	}

	String exportList(DropList list)
	{
		return gson.toJson(list);
	}

	DropList parseJsonImport(String data)
	{
		DropList parsed;
		try
		{
			parsed = gson.fromJson(data, DropList.class);
		}
		catch (JsonSyntaxException ex)
		{
			return null;
		}

		if (parsed == null || parsed.getName() == null)
		{
			return null;
		}

		List<Integer> itemIds = cleanItems(parsed.getItemIds());
		return new DropList(null, parsed.getName(), itemIds, cleanNoted(parsed.getNotedItemIds(), itemIds), false);
	}

	DropList addImportedList(String name, List<Integer> itemIds, Set<Integer> notedItemIds)
	{
		List<Integer> cleaned = cleanItems(itemIds);
		DropList list = new DropList(UUID.randomUUID().toString(), name, cleaned, cleanNoted(notedItemIds, cleaned), false);
		lists.add(list);
		save();
		return list;
	}

	private static List<Integer> cleanItems(List<Integer> itemIds)
	{
		return itemIds == null ? new ArrayList<>()
			: itemIds.stream().filter(Objects::nonNull).distinct().collect(Collectors.toList());
	}

	/** Only items on the list can have their noted form dropped. Lists from older versions have none. */
	private static Set<Integer> cleanNoted(Set<Integer> notedItemIds, List<Integer> itemIds)
	{
		Set<Integer> cleaned = new LinkedHashSet<>();
		if (notedItemIds != null)
		{
			cleaned.addAll(notedItemIds);
			cleaned.retainAll(new HashSet<>(itemIds));
		}
		return cleaned;
	}

	void deleteList(DropList list)
	{
		if (lists.remove(list))
		{
			save();
		}
	}

	/** Puts a deleted list back in its place. */
	void restoreList(DropList list, int index)
	{
		lists.add(Math.min(index, lists.size()), list);
		save();
	}

	void sortLists(List<String> listIds)
	{
		Map<String, Integer> order = new HashMap<>(listIds.size() * 4 / 3 + 1);
		for (int i = 0; i < listIds.size(); i++)
		{
			order.putIfAbsent(listIds.get(i), i);
		}

		List<DropList> before = new ArrayList<>(lists);
		lists.sort(Comparator.comparingInt(list -> order.getOrDefault(list.getId(), -1)));
		if (!lists.equals(before))
		{
			save();
		}
	}

	void renameList(String listId, String name)
	{
		findList(listId).filter(list -> !name.equals(list.getName())).ifPresent(list ->
		{
			list.setName(name);
			save();
		});
	}

	void setListEnabled(String listId, boolean enabled)
	{
		findList(listId).filter(list -> list.isEnabled() != enabled).ifPresent(list ->
		{
			list.setEnabled(enabled);
			save();
		});
	}

	/** Whether all lists are off, regardless of which are enabled. */
	boolean isPaused()
	{
		return config.paused();
	}

	void setPaused(boolean paused)
	{
		config.setPaused(paused);
	}

	/**
	 * Removes and then adds items, writing the config only if the list actually changed.
	 */
	void updateItems(String listId, Collection<Integer> removed, Collection<Integer> added)
	{
		findList(listId).ifPresent(list ->
		{
			Set<Integer> updated = new LinkedHashSet<>(list.getItemIds());
			updated.removeAll(removed);
			updated.addAll(added);

			List<Integer> itemIds = new ArrayList<>(updated);
			if (itemIds.equals(list.getItemIds()))
			{
				return;
			}

			list.setItemIds(itemIds);
			list.getNotedItemIds().retainAll(updated);
			save();
		});
	}

	/**
	 * Sets whether the noted forms of these un-noted items are dropped too. Items that are not on the
	 * list yet are added to it, and turning it off keeps them on the list.
	 */
	void setNoted(String listId, Collection<Integer> itemIds, boolean noted)
	{
		findList(listId).ifPresent(list ->
		{
			if (noted)
			{
				updateItems(listId, List.of(), itemIds);
			}
			if (noted ? list.getNotedItemIds().addAll(itemIds) : list.getNotedItemIds().removeAll(itemIds))
			{
				save();
			}
		});
	}

	/** Applies the lists. Called after every change to them or to whether they are paused. */
	void publishLists()
	{
		boolean paused = isPaused();
		List<DropList> copies = new ArrayList<>(lists.size());
		Set<Integer> activeItems = new HashSet<>();
		Set<Integer> activeNotedItems = new HashSet<>();
		for (DropList list : lists)
		{
			copies.add(new DropList(list.getId(), list.getName(), List.copyOf(list.getItemIds()),
				Set.copyOf(list.getNotedItemIds()), list.isEnabled()));
			if (list.isEnabled() && !paused)
			{
				activeItems.addAll(list.getItemIds());
				activeNotedItems.addAll(list.getNotedItemIds());
			}
		}

		snapshot = List.copyOf(copies);
		menuEntrySwapService.applyActiveItems(activeItems, activeNotedItems);
	}

	void shutdown()
	{
		menuEntrySwapService.clearAll();
	}

	Optional<DropList> findList(String listId)
	{
		return lists.stream().filter(list -> list.getId().equals(listId)).findFirst();
	}
}

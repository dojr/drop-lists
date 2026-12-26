package com.droplists;

import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;
import com.google.gson.reflect.TypeToken;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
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
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.Getter;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.game.ItemManager;

@Singleton
class DropListManager
{
	private static final Type LIST_TYPE = new TypeToken<List<DropList>>() {}.getType();

	@Inject
	private ConfigManager configManager;

	@Inject
	private Gson gson;

	@Inject
	private ItemManager itemManager;

	@Inject
	private MenuEntrySwapService menuEntrySwapService;

	// Only touched on the Swing EDT. Other threads must go through itemIdsByList.
	@Getter
	private final List<DropList> lists = new ArrayList<>();

	// Immutable snapshot of the lists' items, read on the client thread.
	private volatile Map<String, Set<Integer>> itemIdsByList = Collections.emptyMap();

	void load()
	{
		lists.clear();
		String json = configManager.getConfiguration(DropListsConfig.CONFIG_GROUP, DropListsConfig.LISTS_KEY);
		if (json != null && !json.isEmpty())
		{
			List<DropList> loaded = gson.fromJson(json, LIST_TYPE);
			if (loaded != null)
			{
				lists.addAll(loaded);
			}
		}

		publishItems();
	}

	void save()
	{
		configManager.setConfiguration(DropListsConfig.CONFIG_GROUP, DropListsConfig.LISTS_KEY, gson.toJson(lists));
	}

	DropList createList(String name)
	{
		DropList list = new DropList(UUID.randomUUID().toString(), name, new ArrayList<>(), true);
		lists.add(list);
		save();
		return list;
	}

	String exportList(DropList list)
	{
		return gson.toJson(list);
	}

	DropList importList(String data)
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

		Set<Integer> items = new LinkedHashSet<>();
		if (parsed.getItemIds() != null)
		{
			items.addAll(parsed.getItemIds());
			items.removeIf(Objects::isNull);
		}

		DropList list = new DropList(UUID.randomUUID().toString(), parsed.getName(), new ArrayList<>(items), false);
		lists.add(list);
		save();
		publishItems();
		return list;
	}

	void deleteList(DropList list)
	{
		lists.remove(list);
		save();
		publishItems();
	}

	/** Puts a deleted list back in its place. */
	void restoreList(DropList list, int index)
	{
		lists.add(Math.min(index, lists.size()), list);
		save();
		publishItems();
	}

	void sortLists(List<String> listIds)
	{
		lists.sort(Comparator.comparingInt(list -> listIds.indexOf(list.getId())));
		save();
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
		findList(listId).ifPresent(list ->
		{
			list.setEnabled(enabled);
			save();
			publishItems();
		});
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
			save();
			publishItems();
		});
	}

	/** Must be called on the client thread. */
	int canonicalize(int itemId)
	{
		return itemManager.canonicalize(itemId);
	}

	/** Safe to call from any thread. */
	boolean listContainsItem(String listId, int canonicalItemId)
	{
		return itemIdsByList.getOrDefault(listId, Collections.emptySet()).contains(canonicalItemId);
	}

	private void publishItems()
	{
		Map<String, Set<Integer>> itemsByList = new HashMap<>();
		Set<Integer> activeItems = new HashSet<>();
		for (DropList list : lists)
		{
			itemsByList.put(list.getId(), new HashSet<>(list.getItemIds()));
			if (list.isEnabled())
			{
				activeItems.addAll(list.getItemIds());
			}
		}

		itemIdsByList = itemsByList;
		menuEntrySwapService.applyActiveItems(activeItems);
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

package com.droplists;

import java.util.Arrays;
import java.util.Collections;
import java.util.Set;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.KeyCode;
import net.runelite.api.Menu;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.events.PostMenuSort;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetUtil;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.util.Text;

@Slf4j
@Singleton
class MenuEntrySwapService
{
	private static final int[] EMPTY_IDS = new int[0];

	@Inject
	private Client client;

	// Written on the Swing EDT (via applyActiveItems/clearAll) and read on the
	// client thread every frame in onPostMenuSort and DropListsOverlay. Swapped
	// atomically as immutable snapshots so reads never need to lock or box.
	@Getter
	private volatile Set<Integer> activeItemIds = Collections.emptySet();
	private volatile int[] activeItemIdsArray = EMPTY_IDS;

	void applyActiveItems(Set<Integer> itemIds)
	{
		if (itemIds.equals(activeItemIds))
		{
			return;
		}

		// Match exact items only. ItemVariationMapping would also group potion doses,
		// charges and poisoned weapons, putting Drop on items that were never listed.
		if (itemIds.isEmpty())
		{
			activeItemIds = Collections.emptySet();
			activeItemIdsArray = EMPTY_IDS;
			log.debug("Active drop-swap items cleared");
			return;
		}

		int[] sorted = new int[itemIds.size()];
		int idx = 0;
		for (Integer id : itemIds)
		{
			sorted[idx++] = id;
		}
		Arrays.sort(sorted);

		activeItemIds = Collections.unmodifiableSet(itemIds);
		activeItemIdsArray = sorted;
		log.debug("Active drop-swap items: {}", activeItemIds);
	}

	void clearAll()
	{
		activeItemIds = Collections.emptySet();
		activeItemIdsArray = EMPTY_IDS;
	}

	boolean hasActiveItems()
	{
		return activeItemIdsArray.length > 0;
	}

	boolean isActive(int itemId)
	{
		int[] active = this.activeItemIdsArray;
		return active.length > 0 && Arrays.binarySearch(active, itemId) >= 0;
	}

	// Runs after default-priority swappers (including RuneLite's Menu Entry Swapper)
	// so active drop lists take priority for left-click Drop without changing other plugins.
	// Runs ahead of LeftClickTracker (-1000) so external overrides running even later are still detected.
	@Subscribe(priority = -500)
	public void onPostMenuSort(PostMenuSort postMenuSort)
	{
		final int[] active = this.activeItemIdsArray;
		if (active.length == 0 || client.isMenuOpen() || client.isWidgetSelected()
			|| client.isKeyPressed(KeyCode.KC_SHIFT))
		{
			return;
		}

		Menu menu = client.getMenu();
		MenuEntry[] entries = menu.getMenuEntries();
		if (entries.length == 0)
		{
			return;
		}

		final int last = entries.length - 1;
		for (int i = 0; i < entries.length; i++)
		{
			MenuEntry entry = entries[i];
			MenuAction type = entry.getType();
			if (type != MenuAction.CC_OP && type != MenuAction.CC_OP_LOW_PRIORITY)
			{
				continue;
			}

			String option = entry.getOption();
			if (option == null)
			{
				continue;
			}
			if (option.indexOf('<') != -1)
			{
				option = Text.removeTags(option);
			}
			if (!"Drop".equalsIgnoreCase(option))
			{
				continue;
			}

			Widget widget = entry.getWidget();
			if (widget == null || WidgetUtil.componentToInterface(widget.getId()) != InterfaceID.INVENTORY)
			{
				continue;
			}

			int itemId = widget.getItemId();
			if (itemId <= 0 || Arrays.binarySearch(active, itemId) < 0)
			{
				continue;
			}

			// Drop is op4/op5 which are CC_OP_LOW_PRIORITY, making them right-click only,
			// or may have been deprioritized by another swapper. Promote so it becomes left-click.
			boolean modified = false;
			if (type == MenuAction.CC_OP_LOW_PRIORITY)
			{
				entry.setType(MenuAction.CC_OP);
				modified = true;
			}
			if (entry.isDeprioritized())
			{
				entry.setDeprioritized(false);
				modified = true;
			}

			if (i != last)
			{
				MenuEntry topEntry = entries[last];
				if (topEntry.getType() == MenuAction.CC_OP_LOW_PRIORITY)
				{
					topEntry.setType(MenuAction.CC_OP);
				}

				entries[i] = topEntry;
				entries[last] = entry;
				modified = true;
			}

			if (modified)
			{
				menu.setMenuEntries(entries);
			}
			return;
		}
	}
}

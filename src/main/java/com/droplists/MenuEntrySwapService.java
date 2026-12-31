package com.droplists;

import java.util.Arrays;
import java.util.Set;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.ItemComposition;
import net.runelite.api.KeyCode;
import net.runelite.api.Menu;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.events.PostMenuSort;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetUtil;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.game.ItemManager;
import net.runelite.client.util.Text;

@Slf4j
@Singleton
class MenuEntrySwapService
{
	private static final int[] EMPTY_IDS = new int[0];

	@Inject
	private Client client;

	@Inject
	private ItemManager itemManager;

	@Inject
	private ClueProtectionService clueProtectionService;

	// Written on the Swing EDT (via applyActiveItems/clearAll) and read on the
	// client thread every frame in onPostMenuSort and DropListsOverlay. Sorted and
	// never changed after being assigned, so reads never need to lock or box.
	private volatile int[] activeItemIds = EMPTY_IDS;
	// The un-noted ids of the items whose noted form is active
	private volatile int[] activeNotedItemIds = EMPTY_IDS;

	/** Both sets hold un-noted ids, the second those whose noted form is dropped too. */
	void applyActiveItems(Set<Integer> itemIds, Set<Integer> notedItemIds)
	{
		// Match exact items only. ItemVariationMapping would also group potion doses,
		// charges and poisoned weapons, putting Drop on items that were never listed.
		activeItemIds = toSortedArray(itemIds);
		activeNotedItemIds = toSortedArray(notedItemIds);
		log.debug("Active drop-swap items: {}, also noted: {}", itemIds, notedItemIds);
	}

	private static int[] toSortedArray(Set<Integer> itemIds)
	{
		return itemIds.stream().mapToInt(Integer::intValue).sorted().toArray();
	}

	void clearAll()
	{
		activeItemIds = EMPTY_IDS;
		activeNotedItemIds = EMPTY_IDS;
	}

	boolean hasActiveItems()
	{
		return activeItemIds.length > 0;
	}

	/** Whether a left-click should drop this item, which can be noted. Must be called on the client thread. */
	boolean isActive(int itemId)
	{
		if (Arrays.binarySearch(activeItemIds, itemId) >= 0)
		{
			return !clueProtectionService.isProtected(itemId);
		}

		int[] activeNoted = this.activeNotedItemIds;
		if (activeNoted.length == 0)
		{
			return false;
		}
		ItemComposition composition = itemManager.getItemComposition(itemId);
		return ItemLookup.isNoted(composition)
			&& Arrays.binarySearch(activeNoted, composition.getLinkedNoteId()) >= 0;
	}

	// Runs after default-priority swappers (including RuneLite's Menu Entry Swapper)
	// so active drop lists (and STASH/clue wear overrides) take priority without changing other plugins.
	@Subscribe(priority = -10)
	public void onPostMenuSort(PostMenuSort postMenuSort)
	{
		boolean hasActive = hasActiveItems();
		boolean hasProtected = clueProtectionService.hasProtectedItems();
		if ((!hasActive && !hasProtected) || client.isMenuOpen() || client.isWidgetSelected()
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

			boolean equipOption = isEquipOption(option);
			boolean dropOption = !equipOption && "Drop".equalsIgnoreCase(option);
			if (!equipOption && !dropOption)
			{
				continue;
			}

			Widget widget = entry.getWidget();
			if (widget == null || WidgetUtil.componentToInterface(widget.getId()) != InterfaceID.INVENTORY)
			{
				continue;
			}

			int itemId = widget.getItemId();
			if (itemId <= 0)
			{
				continue;
			}

			if (equipOption)
			{
				if (!hasProtected || !clueProtectionService.isProtected(itemId))
				{
					continue;
				}
			}
			else if (!hasActive || !isActive(itemId))
			{
				continue;
			}

			// Promote the target option (Wear/Wield/Equip for protected clue items, Drop for active
			// drop lists) so it becomes left-click even if deprioritized by another swapper.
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

	private static boolean isEquipOption(String option)
	{
		return "Wear".equalsIgnoreCase(option)
			|| "Wield".equalsIgnoreCase(option)
			|| "Equip".equalsIgnoreCase(option);
	}
}

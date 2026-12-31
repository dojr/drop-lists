package com.droplists;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.plugins.cluescrolls.clues.EmoteClue;
import net.runelite.client.plugins.cluescrolls.clues.item.ItemRequirement;
import net.runelite.client.util.Text;

/**
 * Temporarily exempts STASH-withdrawn items and active emote clue requirements from left-click
 * drop so their normal Wear/Wield left-click stays intact while doing a clue step.
 * All state is accessed on the client thread.
 */
@Slf4j
@Singleton
class ClueProtectionService
{
	private static final String STASH_WITHDRAW_MESSAGE = "You withdraw your items from the STASH unit.";
	private static final String STASH_DEPOSIT_MESSAGE = "You deposit your items into the STASH unit.";
	private static final int STASH_EVENT_TICK_WINDOW = 1;

	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private DropListsConfig config;

	private final Set<Integer> stashProtectedItemIds = new HashSet<>();
	private Map<Integer, Integer> lastInventoryCounts = Collections.emptyMap();
	private boolean inventorySeeded;
	private final Set<Integer> lastAddedItemIds = new HashSet<>();
	private int lastAddedTick = -1;
	private int pendingStashWithdrawTick = -1;

	private EmoteClue activeEmoteClue;
	private String lastClueText;

	void seedInventory()
	{
		ItemContainer inventory = client.getItemContainer(InventoryID.INV);
		if (inventory != null)
		{
			lastInventoryCounts = countItems(inventory);
			inventorySeeded = true;
		}
	}

	void reset()
	{
		stashProtectedItemIds.clear();
		lastInventoryCounts = Collections.emptyMap();
		inventorySeeded = false;
		lastAddedItemIds.clear();
		lastAddedTick = -1;
		pendingStashWithdrawTick = -1;
		activeEmoteClue = null;
		lastClueText = null;
	}

	/** Whether any STASH or emote clue protection is currently active. Must be called on the client thread. */
	boolean hasProtectedItems()
	{
		return (config.protectStashItems() && !stashProtectedItemIds.isEmpty())
			|| (config.protectEmoteClueItems() && activeEmoteClue != null);
	}

	/** Whether this item should override left-click to Wear/Wield/Equip right now. Must be called on the client thread. */
	boolean isProtected(int itemId)
	{
		if (config.protectStashItems() && stashProtectedItemIds.contains(itemId))
		{
			return true;
		}

		if (config.protectEmoteClueItems() && activeEmoteClue != null)
		{
			ItemRequirement[] requirements = activeEmoteClue.getItemRequirements();
			if (requirements != null)
			{
				for (ItemRequirement requirement : requirements)
				{
					if (requirement.fulfilledBy(itemId))
					{
						return true;
					}
				}
			}
		}

		return false;
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		if (event.getGameState() == GameState.LOGIN_SCREEN)
		{
			reset();
		}
	}

	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged event)
	{
		if (event.getContainerId() != InventoryID.INV)
		{
			return;
		}

		Map<Integer, Integer> currentCounts = countItems(event.getItemContainer());
		if (inventorySeeded)
		{
			Set<Integer> added = findAddedItems(lastInventoryCounts, currentCounts);
			if (!added.isEmpty())
			{
				int tick = client.getTickCount();
				if (pendingStashWithdrawTick >= 0 && Math.abs(tick - pendingStashWithdrawTick) <= STASH_EVENT_TICK_WINDOW)
				{
					stashProtectedItemIds.addAll(added);
					pendingStashWithdrawTick = -1;
					log.debug("Protected STASH items (after message): {}", added);
				}
				else
				{
					lastAddedItemIds.clear();
					lastAddedItemIds.addAll(added);
					lastAddedTick = tick;
				}
			}
		}
		else
		{
			inventorySeeded = true;
		}

		lastInventoryCounts = currentCounts;
	}

	@Subscribe
	public void onChatMessage(ChatMessage event)
	{
		ChatMessageType type = event.getType();
		if (type != ChatMessageType.GAMEMESSAGE && type != ChatMessageType.SPAM)
		{
			return;
		}

		String message = Text.removeTags(event.getMessage());
		if (STASH_WITHDRAW_MESSAGE.equals(message))
		{
			int tick = client.getTickCount();
			if (lastAddedTick >= 0 && Math.abs(tick - lastAddedTick) <= STASH_EVENT_TICK_WINDOW
				&& !lastAddedItemIds.isEmpty())
			{
				stashProtectedItemIds.addAll(lastAddedItemIds);
				log.debug("Protected STASH items (after container): {}", lastAddedItemIds);
				lastAddedItemIds.clear();
				lastAddedTick = -1;
			}
			else
			{
				pendingStashWithdrawTick = tick;
			}
		}
		else if (STASH_DEPOSIT_MESSAGE.equals(message))
		{
			stashProtectedItemIds.clear();
			pendingStashWithdrawTick = -1;
			activeEmoteClue = null;
			log.debug("Cleared STASH and emote clue protection on STASH deposit");
		}
		else if (message.startsWith("You have completed ") && message.contains("Treasure Trail"))
		{
			activeEmoteClue = null;
			lastClueText = null;
			log.debug("Cleared emote clue protection on clue completion");
		}
	}

	@Subscribe
	public void onWidgetLoaded(WidgetLoaded event)
	{
		if (event.getGroupId() == InterfaceID.TRAIL_CLUETEXT)
		{
			clientThread.invokeLater(this::readOpenClue);
		}
	}

	private void readOpenClue()
	{
		Widget clueWidget = client.getWidget(InterfaceID.TrailCluetext.TEXT);
		if (clueWidget == null)
		{
			return;
		}

		String rawText = clueWidget.getText();
		if (rawText == null || rawText.isEmpty())
		{
			return;
		}

		String text = Text.sanitizeMultilineText(rawText);
		if (text.isEmpty())
		{
			return;
		}

		EmoteClue clue = EmoteClue.forText(text);
		boolean differentClue = lastClueText != null && !text.equalsIgnoreCase(lastClueText);
		if (differentClue || (!stashProtectedItemIds.isEmpty() && !matchesClue(clue, stashProtectedItemIds)))
		{
			stashProtectedItemIds.clear();
			pendingStashWithdrawTick = -1;
			log.debug("Cleared STASH protection on new clue step");
		}

		lastClueText = text;
		activeEmoteClue = clue;
		log.debug("Read clue step, emote clue matched: {}", activeEmoteClue != null);
	}

	private static boolean matchesClue(EmoteClue clue, Set<Integer> itemIds)
	{
		if (clue == null || clue.getItemRequirements() == null)
		{
			return false;
		}

		for (ItemRequirement requirement : clue.getItemRequirements())
		{
			for (int itemId : itemIds)
			{
				if (requirement.fulfilledBy(itemId))
				{
					return true;
				}
			}
		}
		return false;
	}

	private static Map<Integer, Integer> countItems(ItemContainer container)
	{
		if (container == null)
		{
			return Collections.emptyMap();
		}

		Item[] items = container.getItems();
		Map<Integer, Integer> counts = new HashMap<>(items.length * 4 / 3 + 1);
		for (Item item : items)
		{
			if (item.getId() > 0 && item.getQuantity() > 0)
			{
				counts.merge(item.getId(), item.getQuantity(), Integer::sum);
			}
		}
		return counts;
	}

	private static Set<Integer> findAddedItems(Map<Integer, Integer> previous, Map<Integer, Integer> current)
	{
		Set<Integer> added = new HashSet<>();
		for (Map.Entry<Integer, Integer> entry : current.entrySet())
		{
			int prevQty = previous.getOrDefault(entry.getKey(), 0);
			if (entry.getValue() > prevQty)
			{
				added.add(entry.getKey());
			}
		}
		return added;
	}
}

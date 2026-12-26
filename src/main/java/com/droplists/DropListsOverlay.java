package com.droplists;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.Map;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.ItemComposition;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.WidgetItem;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.overlay.WidgetItemOverlay;

/**
 * Outlines the inventory items that a left-click drops.
 */
class DropListsOverlay extends WidgetItemOverlay
{
	private static final int PRICE_CACHE_TICKS = 5;

	private static final class ItemInfo
	{
		final boolean droppable;
		final int haPrice;
		long unitValue;
		int priceTick = -1;

		ItemInfo(boolean droppable, int haPrice)
		{
			this.droppable = droppable;
			this.haPrice = haPrice;
		}
	}

	private final Client client;
	private final MenuEntrySwapService menuEntrySwapService;
	private final ItemManager itemManager;
	private final DropListsConfig config;

	// Client-thread cache of immutable ItemComposition properties and short-lived GE values.
	private final Map<Integer, ItemInfo> itemInfoCache = new HashMap<>();

	// Frame-scoped config snapshots populated once in render(Graphics2D).
	private boolean inFrameRender;
	private int frameValueWarning;
	private Color frameHighlightColor;
	private Color frameValuableColor;
	private int frameTick;

	@Inject
	DropListsOverlay(Client client, MenuEntrySwapService menuEntrySwapService, ItemManager itemManager,
		DropListsConfig config)
	{
		this.client = client;
		this.menuEntrySwapService = menuEntrySwapService;
		this.itemManager = itemManager;
		this.config = config;
		// The only interface where left-click is swapped
		showOnInterfaces(InterfaceID.INVENTORY);
	}

	void clearCache()
	{
		itemInfoCache.clear();
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		if (!menuEntrySwapService.hasActiveItems() || !config.highlightItems())
		{
			return null;
		}

		inFrameRender = true;
		frameValueWarning = config.valueWarning();
		frameHighlightColor = config.highlightColor();
		frameValuableColor = frameValueWarning > 0 ? config.valuableColor() : null;
		frameTick = client.getTickCount();
		try
		{
			return super.render(graphics);
		}
		finally
		{
			inFrameRender = false;
		}
	}

	@Override
	public void renderItemOverlay(Graphics2D graphics, int itemId, WidgetItem widgetItem)
	{
		if (!menuEntrySwapService.isActive(itemId))
		{
			return;
		}

		if (!inFrameRender && !config.highlightItems())
		{
			return;
		}

		ItemInfo info = itemInfoCache.get(itemId);
		if (info == null)
		{
			ItemComposition composition = itemManager.getItemComposition(itemId);
			info = new ItemInfo(hasDropAction(composition.getInventoryActions()), composition.getHaPrice());
			itemInfoCache.put(itemId, info);
		}

		if (!info.droppable)
		{
			// Can only be destroyed or released, which is never swapped
			return;
		}

		int quantity = widgetItem.getQuantity();
		int warning = inFrameRender ? frameValueWarning : config.valueWarning();
		boolean valuable = false;
		if (warning > 0)
		{
			int tick = inFrameRender ? frameTick : client.getTickCount();
			long unitValue;
			if (tick > 0 && info.priceTick >= 0 && tick >= info.priceTick && tick - info.priceTick < PRICE_CACHE_TICKS)
			{
				unitValue = info.unitValue;
			}
			else
			{
				unitValue = Math.max(itemManager.getItemPrice(itemId), info.haPrice);
				if (tick > 0)
				{
					info.unitValue = unitValue;
					info.priceTick = tick;
				}
			}
			valuable = unitValue * quantity >= warning;
		}

		Color color = valuable
			? (inFrameRender ? frameValuableColor : config.valuableColor())
			: (inFrameRender ? frameHighlightColor : config.highlightColor());
		BufferedImage outline = itemManager.getItemOutline(itemId, quantity, color);
		Rectangle bounds = widgetItem.getCanvasBounds();
		graphics.drawImage(outline, bounds.x, bounds.y, null);
	}

	static boolean hasDropAction(String[] actions)
	{
		if (actions == null)
		{
			return false;
		}
		for (String action : actions)
		{
			if ("Drop".equals(action))
			{
				return true;
			}
		}
		return false;
	}
}

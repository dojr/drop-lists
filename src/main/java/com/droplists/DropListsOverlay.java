package com.droplists;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import javax.inject.Inject;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.WidgetItem;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.overlay.WidgetItemOverlay;

/**
 * Outlines the inventory items that a left-click drops.
 */
class DropListsOverlay extends WidgetItemOverlay
{
	private final MenuEntrySwapService menuEntrySwapService;
	private final ItemLookup itemLookup;
	private final ItemManager itemManager;
	private final DropListsConfig config;

	@Inject
	DropListsOverlay(MenuEntrySwapService menuEntrySwapService, ItemLookup itemLookup, ItemManager itemManager,
		DropListsConfig config)
	{
		this.menuEntrySwapService = menuEntrySwapService;
		this.itemLookup = itemLookup;
		this.itemManager = itemManager;
		this.config = config;
		// The only interface where left-click is swapped
		showOnInterfaces(InterfaceID.INVENTORY);
	}

	@Override
	public void renderItemOverlay(Graphics2D graphics, int itemId, WidgetItem widgetItem)
	{
		if (!menuEntrySwapService.isActive(itemId) || !config.highlightItems())
		{
			return;
		}

		if (!Arrays.asList(itemManager.getItemComposition(itemId).getInventoryActions()).contains("Drop"))
		{
			// Can only be destroyed or released, which is never swapped
			return;
		}

		int quantity = widgetItem.getQuantity();
		boolean valuable = itemLookup.isValuable(itemLookup.getItemValue(itemId) * quantity);
		Color color = valuable ? config.valuableColor() : config.highlightColor();
		BufferedImage outline = itemManager.getItemOutline(itemId, quantity, color);
		Rectangle bounds = widgetItem.getCanvasBounds();
		graphics.drawImage(outline, bounds.x, bounds.y, null);
	}
}

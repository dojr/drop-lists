package com.droplists;

import java.awt.Dimension;
import java.awt.Graphics;
import javax.swing.JComponent;
import net.runelite.api.Constants;
import net.runelite.client.game.ItemManager;
import net.runelite.client.util.AsyncBufferedImage;

/**
 * Shows an item's icon, loading it only once it is scrolled into view.
 */
class ItemIcon extends JComponent
{
	private final ItemManager itemManager;
	private final int itemId;
	private AsyncBufferedImage image;

	ItemIcon(ItemManager itemManager, int itemId)
	{
		this.itemManager = itemManager;
		this.itemId = itemId;
		setPreferredSize(new Dimension(Constants.ITEM_SPRITE_WIDTH, Constants.ITEM_SPRITE_HEIGHT));
	}

	@Override
	protected void paintComponent(Graphics g)
	{
		if (image == null)
		{
			image = itemManager.getImage(itemId);
			image.onLoaded(this::repaint);
		}
		g.drawImage(image, 0, (getHeight() - image.getHeight()) / 2, null);
	}
}

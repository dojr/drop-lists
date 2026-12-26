package com.droplists;

import java.awt.Color;
import net.runelite.client.config.Alpha;
import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.Range;
import net.runelite.client.config.Units;

@ConfigGroup(DropListsConfig.CONFIG_GROUP)
public interface DropListsConfig extends Config
{
	String CONFIG_GROUP = "drop-lists";
	String LISTS_KEY = "lists";

	@ConfigItem(
		keyName = "highlightItems",
		name = "Highlight items",
		description = "Outline the inventory items that a left-click drops",
		position = 1
	)
	default boolean highlightItems()
	{
		return true;
	}

	@Alpha
	@ConfigItem(
		keyName = "highlightColor",
		name = "Highlight color",
		description = "Color of the outline",
		position = 2
	)
	default Color highlightColor()
	{
		return new Color(218, 165, 32);
	}

	@Range
	@Units(" gp")
	@ConfigItem(
		keyName = "valueWarning",
		name = "Value warning",
		description = "Mark items on your lists that are worth at least this much, by the higher of their"
			+ " Grand Exchange price and high alchemy value. Set to 0 to turn off.",
		position = 3
	)
	default int valueWarning()
	{
		return 100_000;
	}

	@Alpha
	@ConfigItem(
		keyName = "valuableColor",
		name = "Valuable color",
		description = "Color of the outline of items above the value warning",
		position = 4
	)
	default Color valuableColor()
	{
		return Color.RED;
	}

	@ConfigItem(
		keyName = "menuNeedsShift",
		name = "Hold Shift for list menu",
		description = "Only show the Drop lists menu on inventory items when right-clicking with Shift held",
		position = 5
	)
	default boolean menuNeedsShift()
	{
		return true;
	}
}

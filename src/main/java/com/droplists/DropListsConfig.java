package com.droplists;

import java.awt.Color;
import net.runelite.client.config.Alpha;
import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.Keybind;
import net.runelite.client.config.Range;
import net.runelite.client.config.Units;

@ConfigGroup(DropListsConfig.CONFIG_GROUP)
public interface DropListsConfig extends Config
{
	String CONFIG_GROUP = "drop-lists";
	String LISTS_KEY = "lists";
	String PAUSED_KEY = "paused";
	String VALUE_WARNING_KEY = "valueWarning";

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
		keyName = VALUE_WARNING_KEY,
		name = "Value warning",
		description = "Prevent adding items worth at least this much and mark them if already listed, by the higher of their"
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

	@ConfigItem(
		keyName = "toggleHotkey",
		name = "Toggle all lists",
		description = "Turn all lists off, and back on again as they were",
		position = 6
	)
	default Keybind toggleHotkey()
	{
		return Keybind.NOT_SET;
	}

	@ConfigItem(
		keyName = "protectStashItems",
		name = "Wear STASH items",
		description = "Override inventory left-click to Wear/Wield/Equip for items withdrawn from a STASH unit until deposited or the clue step changes",
		position = 7
	)
	default boolean protectStashItems()
	{
		return true;
	}

	@ConfigItem(
		keyName = "protectEmoteClueItems",
		name = "Wear emote clue items",
		description = "Override inventory left-click to Wear/Wield/Equip for items required by the emote clue you last read until you read a different clue",
		position = 8
	)
	default boolean protectEmoteClueItems()
	{
		return false;
	}

	@ConfigItem(
		keyName = PAUSED_KEY,
		name = "",
		description = "",
		hidden = true
	)
	default boolean paused()
	{
		return false;
	}

	@ConfigItem(
		keyName = PAUSED_KEY,
		name = "",
		description = ""
	)
	void setPaused(boolean paused);
}

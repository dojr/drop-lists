package com.droplists;

import lombok.Value;

/** An inventory item whose left-click is not the game's own. */
@Value
class ChangedClick
{
	enum Source
	{
		DROP_LISTS,
		MENU_ENTRY_SWAPPER,
		OTHER
	}

	Source source;
	int itemId;
	String name;
	String originalOption;
	String option;

	/** Whether the item is on an active drop list, but something else decides its left-click. */
	boolean overridesDrop;
}

package com.droplists;

import lombok.Value;

@Value
class ListedItem
{
	int id;
	String name;
	long value;
	/** Whether the item has a noted form. */
	boolean noteable;
}

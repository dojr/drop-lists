package com.droplists;

import lombok.Value;

@Value
class ListedItem
{
	int id;
	String name;
	long value;
	boolean droppable;
}

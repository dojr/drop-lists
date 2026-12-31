package com.droplists;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class DropList
{
	private String id;
	private String name;
	// Always un-noted
	private List<Integer> itemIds = new ArrayList<>();
	// Those of the items above whose noted form is dropped too
	private Set<Integer> notedItemIds = new LinkedHashSet<>();
	private boolean enabled;
}

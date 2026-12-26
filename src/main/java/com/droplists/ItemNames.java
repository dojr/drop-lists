package com.droplists;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;
import javax.inject.Singleton;

/**
 * The bundled item list, which unlike RuneLite's price list includes untradeable items.
 * Run "./gradlew updateItemNames" to update it after a game update.
 */
@Singleton
class ItemNames
{
	private static final String RESOURCE = "item_names.tsv";

	private Map<String, List<Integer>> idsByName;

	/**
	 * Returns every item with exactly this name, ignoring case. Different items can share a name.
	 */
	List<Integer> find(String name)
	{
		return getIdsByName().getOrDefault(name, List.of());
	}

	/**
	 * Returns the items whose lower case name matches.
	 */
	Map<String, List<Integer>> search(Predicate<String> matches)
	{
		Map<String, List<Integer>> found = new LinkedHashMap<>();
		getIdsByName().forEach((name, itemIds) ->
		{
			if (matches.test(name.toLowerCase()))
			{
				found.put(name, itemIds);
			}
		});
		return found;
	}

	private synchronized Map<String, List<Integer>> getIdsByName()
	{
		if (idsByName == null)
		{
			idsByName = load();
		}
		return idsByName;
	}

	private static Map<String, List<Integer>> load()
	{
		Map<String, List<Integer>> idsByName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		try (BufferedReader reader = new BufferedReader(new InputStreamReader(
			ItemNames.class.getResourceAsStream(RESOURCE), StandardCharsets.UTF_8)))
		{
			String line;
			while ((line = reader.readLine()) != null)
			{
				String[] columns = line.split("\t");
				List<Integer> ids = idsByName.computeIfAbsent(columns[0], n -> new ArrayList<>());
				for (String id : columns[1].split(","))
				{
					ids.add(Integer.valueOf(id));
				}
			}
		}
		catch (IOException ex)
		{
			throw new UncheckedIOException(ex);
		}
		return idsByName;
	}
}

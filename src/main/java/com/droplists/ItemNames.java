package com.droplists;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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

	static final class NameEntry
	{
		final String name;
		final String lowerName;
		final int firstId;
		final List<Integer> ids;

		NameEntry(String name, String lowerName, List<Integer> ids)
		{
			this.name = name;
			this.lowerName = lowerName;
			this.firstId = ids.get(0);
			this.ids = ids;
		}
	}

	private static final class Data
	{
		final NameEntry[] entries;
		final Map<String, NameEntry> byLowerName;

		Data(NameEntry[] entries, Map<String, NameEntry> byLowerName)
		{
			this.entries = entries;
			this.byLowerName = byLowerName;
		}
	}

	private volatile Data data;

	/** Loads and indexes the bundled item list ahead of time. Safe to call off the EDT. */
	void preload()
	{
		getData();
	}

	/**
	 * Returns every item with exactly this name, ignoring case. Different items can share a name.
	 */
	List<Integer> find(String name)
	{
		NameEntry entry = getData().byLowerName.get(name.toLowerCase(Locale.ROOT));
		return entry != null ? entry.ids : List.of();
	}

	/** O(1) lookup by already-lowercased name. */
	NameEntry findEntry(String lowerName)
	{
		return getData().byLowerName.get(lowerName);
	}

	/** All bundled items, sorted case-insensitively by name. */
	NameEntry[] getEntries()
	{
		return getData().entries;
	}

	/**
	 * Returns the items whose lower case name matches.
	 */
	Map<String, List<Integer>> search(Predicate<String> matches)
	{
		Map<String, List<Integer>> found = new LinkedHashMap<>();
		for (NameEntry entry : getData().entries)
		{
			if (matches.test(entry.lowerName))
			{
				found.put(entry.name, entry.ids);
			}
		}
		return found;
	}

	private Data getData()
	{
		Data loaded = this.data;
		if (loaded == null)
		{
			synchronized (this)
			{
				loaded = this.data;
				if (loaded == null)
				{
					loaded = load();
					this.data = loaded;
				}
			}
		}
		return loaded;
	}

	private static Data load()
	{
		Map<String, List<Integer>> idsByLower = new HashMap<>(16384);
		Map<String, String> nameByLower = new HashMap<>(16384);
		try (BufferedReader reader = new BufferedReader(new InputStreamReader(
			ItemNames.class.getResourceAsStream(RESOURCE), StandardCharsets.UTF_8)))
		{
			String line;
			while ((line = reader.readLine()) != null)
			{
				int tab = line.indexOf('\t');
				if (tab < 0)
				{
					continue;
				}

				String name = line.substring(0, tab);
				String lower = name.toLowerCase(Locale.ROOT);
				int idStart = tab + 1;
				int comma = line.indexOf(',', idStart);
				List<Integer> existing = idsByLower.get(lower);

				if (existing == null && comma < 0)
				{
					int id = Integer.parseInt(line, idStart, line.length(), 10);
					idsByLower.put(lower, List.of(id));
					nameByLower.put(lower, name);
				}
				else
				{
					List<Integer> ids;
					if (existing == null)
					{
						ids = new ArrayList<>(4);
						idsByLower.put(lower, ids);
						nameByLower.put(lower, name);
					}
					else if (existing instanceof ArrayList)
					{
						ids = existing;
					}
					else
					{
						ids = new ArrayList<>(existing);
						idsByLower.put(lower, ids);
					}

					int pos = idStart;
					while (true)
					{
						int nextComma = line.indexOf(',', pos);
						if (nextComma < 0)
						{
							ids.add(Integer.parseInt(line, pos, line.length(), 10));
							break;
						}
						ids.add(Integer.parseInt(line, pos, nextComma, 10));
						pos = nextComma + 1;
					}
				}
			}
		}
		catch (IOException ex)
		{
			throw new UncheckedIOException(ex);
		}

		NameEntry[] entries = new NameEntry[idsByLower.size()];
		int idx = 0;
		Map<String, NameEntry> byLowerName = new HashMap<>(entries.length * 4 / 3 + 1);
		for (Map.Entry<String, List<Integer>> e : idsByLower.entrySet())
		{
			String lower = e.getKey();
			NameEntry entry = new NameEntry(nameByLower.get(lower), lower, e.getValue());
			entries[idx++] = entry;
			byLowerName.put(lower, entry);
		}
		Arrays.sort(entries, (a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.name, b.name));
		return new Data(entries, byLowerName);
	}
}

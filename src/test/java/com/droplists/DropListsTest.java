package com.droplists;

import com.google.gson.Gson;
import com.google.inject.Guice;
import com.google.inject.Injector;
import com.google.inject.Singleton;
import java.awt.Component;
import java.awt.Container;
import java.awt.event.ContainerAdapter;
import java.awt.event.ContainerEvent;
import java.awt.event.FocusEvent;
import java.awt.event.FocusListener;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Item;
import net.runelite.api.ItemComposition;
import net.runelite.api.ItemContainer;
import net.runelite.api.Menu;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.events.PostMenuSort;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.events.ProfileChanged;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.ColorScheme;
import net.runelite.http.api.item.ItemPrice;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import org.junit.Before;
import org.junit.Test;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Drives the real panel, manager and swap service. Only the game client is faked.
 */
public class DropListsTest
{
	private static final int COPPER_ORE = 436;
	private static final int TIN_ORE = 438;
	private static final int IRON_ORE = 440;
	private static final int PRAYER_POTION_4 = 2434;
	private static final int PRAYER_POTION_1 = 143;
	private static final int DRAGON_DAGGER = 1215;
	private static final int DRAGON_DAGGER_PP = 5698;
	// Untradeable, so the price search does not know it
	private static final int PAYDIRT = 12011;
	private static final int DAMAGED_ARMOUR = 697;

	/** Queues work like the game does, so tests decide when the next frame runs. */
	private static class FakeClientThread extends ClientThread
	{
		private final Queue<BooleanSupplier> queue = new ArrayDeque<>();

		@Override
		public void invoke(Runnable r)
		{
			invokeLater(r);
		}

		@Override
		public void invoke(BooleanSupplier r)
		{
			invokeLater(r);
		}

		@Override
		public void invokeLater(Runnable r)
		{
			invokeLater(() ->
			{
				r.run();
				return true;
			});
		}

		@Override
		public void invokeLater(BooleanSupplier r)
		{
			queue.add(r);
		}

		void runFrame()
		{
			for (int i = queue.size(); i > 0; i--)
			{
				BooleanSupplier r = queue.remove();
				if (!r.getAsBoolean())
				{
					queue.add(r);
				}
			}
		}
	}

	private final Map<Integer, String> itemNames = new HashMap<>();
	private final List<ItemPrice> prices = new ArrayList<>();
	private final Map<String, String> config = new HashMap<>();
	private final FakeClientThread clientThread = new FakeClientThread();
	private final Client client = mock(Client.class);
	private final ItemManager itemManager = mock(ItemManager.class);
	private final ConfigManager configManager = mock(ConfigManager.class);

	private Injector injector;
	private DropListManager manager;
	private DropListsPanel panel;

	@Before
	public void before() throws Exception
	{
		addTradeable(COPPER_ORE, "Copper ore");
		addTradeable(TIN_ORE, "Tin ore");
		addTradeable(IRON_ORE, "Iron ore");
		addTradeable(PRAYER_POTION_1, "Prayer potion(1)");
		addTradeable(PRAYER_POTION_4, "Prayer potion(4)");
		addTradeable(DRAGON_DAGGER, "Dragon dagger");
		addTradeable(DRAGON_DAGGER_PP, "Dragon dagger(p++)");
		itemNames.put(PAYDIRT, "Pay-dirt");

		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(itemManager.canonicalize(anyInt())).thenAnswer(i -> i.getArgument(0));
		when(itemManager.getItemComposition(anyInt())).thenAnswer(i ->
		{
			ItemComposition composition = mock(ItemComposition.class);
			when(composition.getName()).thenReturn(itemNames.getOrDefault(i.<Integer>getArgument(0), "null"));
			return composition;
		});
		when(itemManager.search(anyString())).thenAnswer(i ->
		{
			String query = i.<String>getArgument(0).toLowerCase();
			return prices.stream().filter(p -> p.getName().toLowerCase().contains(query)).collect(Collectors.toList());
		});
		when(configManager.getConfiguration(anyString(), anyString())).thenAnswer(i -> config.get(i.<String>getArgument(1)));
		doAnswer(i -> config.put(i.getArgument(1), i.getArgument(2)))
			.when(configManager).setConfiguration(anyString(), anyString(), any(String.class));

		injector = Guice.createInjector(binder ->
		{
			binder.bind(Client.class).toInstance(client);
			binder.bind(ClientThread.class).toInstance(clientThread);
			binder.bind(ItemManager.class).toInstance(itemManager);
			binder.bind(ConfigManager.class).toInstance(configManager);
			binder.bind(ClientToolbar.class).toInstance(mock(ClientToolbar.class));
			binder.bind(EventBus.class).toInstance(mock(EventBus.class));
			binder.bind(Gson.class).toInstance(new Gson());
			// Share the panel between the plugin and the test
			binder.bind(DropListsPanel.class).in(Singleton.class);
		});
		manager = injector.getInstance(DropListManager.class);
		SwingUtilities.invokeAndWait(() -> panel = injector.getInstance(DropListsPanel.class));
	}

	@Test
	public void leavingEditorUntouchedKeepsUntradeableItems() throws Exception
	{
		DropList list = createList("Mining", IRON_ORE, PAYDIRT);
		openEditor("Mining");
		settle();
		assertEquals("Iron ore, Pay-dirt", itemsText());

		back();
		settle();
		assertEquals(List.of(IRON_ORE, PAYDIRT), list.getItemIds());
	}

	@Test
	public void editingOtherItemsKeepsUntradeableItems() throws Exception
	{
		DropList list = createList("Mining", IRON_ORE, PAYDIRT);
		openEditor("Mining");
		settle();

		type("tin ore, pay-dirt");
		back();
		settle();
		assertEquals(List.of(PAYDIRT, TIN_ORE), list.getItemIds());
	}

	@Test
	public void leavingBeforeNamesLoadKeepsItems() throws Exception
	{
		DropList list = createList("Mining", IRON_ORE, COPPER_ORE);
		openEditor("Mining");
		back();
		settle();
		assertEquals(List.of(IRON_ORE, COPPER_ORE), list.getItemIds());
	}

	@Test
	public void openingAnotherListKeepsPendingEdit() throws Exception
	{
		DropList first = createList("First", IRON_ORE);
		DropList second = createList("Second", COPPER_ORE);
		openEditor("First");
		settle();

		type("Iron ore, Tin ore");
		back();
		openEditor("Second");
		settle();

		assertEquals(List.of(IRON_ORE, TIN_ORE), first.getItemIds());
		assertEquals(List.of(COPPER_ORE), second.getItemIds());
		assertEquals("Copper ore", itemsText());
	}

	@Test
	public void reopeningListShowsPendingEdit() throws Exception
	{
		DropList list = createList("Mining", IRON_ORE);
		openEditor("Mining");
		settle();

		type("Iron ore, Tin ore");
		back();
		openEditor("Mining");
		settle();
		assertEquals("Iron ore, Tin ore", itemsText());

		back();
		settle();
		assertEquals(List.of(IRON_ORE, TIN_ORE), list.getItemIds());
	}

	@Test
	public void newListIsEnabledAndReadyToBeNamed() throws Exception
	{
		onEdt(() -> findButton("New list"::equals).doClick(0));
		settle();
		DropList list = manager.getLists().get(0);
		assertTrue(list.isEnabled());
		assertEquals("New list", find(panel, JTextField.class, f -> true).getSelectedText());

		type("Iron ore");
		back();
		settle();
		assertEquals("Drop", leftClickOption(IRON_ORE));
	}

	@Test
	public void overviewCountsUpdateAfterPendingSave() throws Exception
	{
		createList("Mining", IRON_ORE);
		openEditor("Mining");
		settle();
		type("Iron ore, Tin ore");
		back();
		settle();
		assertNotNull(findButton(text -> text.contains("2 items")));
	}

	@Test
	public void unmatchedNamesStayInTheTextAndAreReported() throws Exception
	{
		DropList list = createList("Mining", IRON_ORE);
		openEditor("Mining");
		settle();

		type("Iron ore, Copper oer, tin ore");
		blurItems();
		settle();
		assertEquals(List.of(IRON_ORE, TIN_ORE), list.getItemIds());
		assertEquals("Iron ore, Copper oer, Tin ore", itemsText());
		assertTrue(statusContains("Copper oer"));

		// Still reported after going back
		back();
		settle();
		assertTrue(statusContains("Copper oer"));
	}

	@Test
	public void untradeableItemsCanBeTyped() throws Exception
	{
		itemNames.put(DAMAGED_ARMOUR, "Damaged armour");
		DropList list = createList("Junk", IRON_ORE);
		openEditor("Junk");
		settle();
		type("Iron ore, damaged armour, null");
		blurItems();
		settle();
		assertEquals(List.of(IRON_ORE, DAMAGED_ARMOUR), list.getItemIds());
		assertEquals("Iron ore, Damaged armour, null", itemsText());
		assertTrue(statusContains("no match for: null."));
	}

	@Test
	public void typedNameCoversEveryUntradeableItemWithThatName() throws Exception
	{
		List<Integer> sameName = injector.getInstance(ItemNames.class).find("graceful hood");
		assertTrue(sameName.size() > 1);
		sameName.forEach(id -> itemNames.put(id, "Graceful hood"));

		DropList list = createList("Junk", IRON_ORE);
		openEditor("Junk");
		settle();
		type("Iron ore, graceful hood");
		blurItems();
		settle();
		assertEquals("Iron ore, Graceful hood", itemsText());
		assertEquals(sameName, list.getItemIds().subList(1, list.getItemIds().size()));

		// Deleting the name removes all of them
		type("Iron ore");
		back();
		settle();
		assertEquals(List.of(IRON_ORE), list.getItemIds());
	}

	@Test
	public void bundledItemListIsUsable()
	{
		ItemNames names = injector.getInstance(ItemNames.class);
		assertEquals(List.of(DAMAGED_ARMOUR), names.find("DAMAGED ARMOUR"));
		assertEquals(List.of(PAYDIRT), names.find("Pay-dirt"));
		// Noted coal is left out
		assertFalse(names.find("Coal").contains(454));
		assertFalse(names.find("Partyhat & specs").isEmpty());
		assertTrue(names.find("null").isEmpty());
		assertTrue(names.find("Damaged armor").isEmpty());
	}

	@Test
	public void nameDeletedDuringLookupIsNotAdded() throws Exception
	{
		DropList list = createList("Mining", IRON_ORE);
		openEditor("Mining");
		settle();
		type("Iron ore, Tin ore");
		blurItems();
		type("Iron ore");
		blurItems();
		settle();
		assertEquals(List.of(IRON_ORE), list.getItemIds());
		assertEquals("Iron ore", itemsText());
	}

	@Test
	public void lookupFinishingAfterReopeningShowsTheItem() throws Exception
	{
		DropList list = createList("Junk", IRON_ORE, COPPER_ORE);
		itemNames.put(DAMAGED_ARMOUR, "Damaged armour");
		openEditor("Junk");
		settle();
		type("Iron ore, Damaged armour");
		// Hold the lookup back until the list has been reopened and loaded
		Queue<BooleanSupplier> lookup = clientThread.queue;
		back();
		List<BooleanSupplier> held = new ArrayList<>(lookup);
		lookup.clear();
		openEditor("Junk");
		settle();
		assertEquals("Iron ore", itemsText());

		lookup.addAll(held);
		settle();
		assertEquals(List.of(IRON_ORE, DAMAGED_ARMOUR), list.getItemIds());
		assertEquals("Iron ore, Damaged armour", itemsText());
	}

	@Test
	public void longReportsAreShortened() throws Exception
	{
		createList("Mining", IRON_ORE);
		openEditor("Mining");
		settle();
		type("x1, x2, x3, x4, x5, x6, x7");
		blurItems();
		settle();
		assertTrue(statusContains("x1, x2, x3, x4, x5 and 2 more"));
	}

	@Test
	public void unmatchedNameIsRetriedOnceItemIsInInventory() throws Exception
	{
		// Newer than the bundled item list
		int newItem = 99999;
		itemNames.put(newItem, "Brand new item");
		DropList list = createList("Mining", IRON_ORE);
		openEditor("Mining");
		settle();
		type("Iron ore, brand new item");
		blurItems();
		settle();
		assertEquals(List.of(IRON_ORE), list.getItemIds());

		ItemContainer inventory = mock(ItemContainer.class);
		when(inventory.getItems()).thenReturn(new Item[]{new Item(-1, 0), new Item(newItem, 1)});
		when(client.getItemContainer(InventoryID.INV)).thenReturn(inventory);
		blurItems();
		settle();
		assertEquals(List.of(IRON_ORE, newItem), list.getItemIds());
		assertFalse(statusContains("No"));
	}

	@Test
	public void inventoryAddAndRemoveUpdateListAndText() throws Exception
	{
		DropList list = createList("Mining", IRON_ORE);
		openEditor("Mining");
		settle();

		panel.addItemFromInventory(PAYDIRT);
		settle();
		assertEquals(List.of(IRON_ORE, PAYDIRT), list.getItemIds());
		assertEquals("Iron ore, Pay-dirt", itemsText());

		panel.removeItemFromInventory(IRON_ORE);
		settle();
		assertEquals(List.of(PAYDIRT), list.getItemIds());
		assertEquals("Pay-dirt", itemsText());
	}

	@Test
	public void inventoryAddDuringPendingSaveKeepsBoth() throws Exception
	{
		DropList list = createList("Mining", IRON_ORE);
		openEditor("Mining");
		settle();

		type("Iron ore, Tin ore");
		blurItems();
		panel.addItemFromInventory(PAYDIRT);
		settle();
		back();
		settle();
		assertEquals(List.of(IRON_ORE, PAYDIRT, TIN_ORE), list.getItemIds());
	}

	@Test
	public void renamingIsSavedWhenThePanelCloses() throws Exception
	{
		DropList list = createList("Mining", IRON_ORE);
		openEditor("Mining");
		settle();
		onEdt(() ->
		{
			find(panel, JTextField.class, f -> true).setText("Ores");
			panel.onDeactivate();
		});
		assertEquals("Ores", list.getName());
	}

	@Test
	public void unchangedListIsNotLookedUpOrWritten() throws Exception
	{
		createList("Mining", IRON_ORE, PAYDIRT);
		openEditor("Mining");
		settle();
		clearInvocations(configManager, itemManager);

		blurItems();
		back();
		settle();
		verify(itemManager, never()).search(anyString());
		verify(configManager, never()).setConfiguration(anyString(), anyString(), any(String.class));
	}

	@Test
	public void editIsSavedOnceAndOnlyLooksUpNewNames() throws Exception
	{
		createList("Mining", IRON_ORE, COPPER_ORE);
		openEditor("Mining");
		settle();
		clearInvocations(configManager, itemManager);

		type("Iron ore, Copper ore, Tin ore");
		blurItems();
		back();
		settle();
		verify(itemManager, times(1)).search(anyString());
		verify(configManager, times(1)).setConfiguration(anyString(), eq(DropListsConfig.LISTS_KEY), any(String.class));
	}

	@Test
	public void onlyExactItemsAreSwapped() throws Exception
	{
		DropList list = createList("Junk", PRAYER_POTION_1, DRAGON_DAGGER);
		onEdt(() -> manager.setListEnabled(list.getId(), true));

		assertEquals("Drop", leftClickOption(PRAYER_POTION_1));
		assertEquals("Drop", leftClickOption(DRAGON_DAGGER));
		assertEquals("Use", leftClickOption(PRAYER_POTION_4));
		assertEquals("Use", leftClickOption(DRAGON_DAGGER_PP));
		assertTrue(manager.listContainsItem(list.getId(), PRAYER_POTION_1));
		assertFalse(manager.listContainsItem(list.getId(), PRAYER_POTION_4));

		onEdt(() -> manager.setListEnabled(list.getId(), false));
		assertEquals("Use", leftClickOption(PRAYER_POTION_1));
	}

	@Test
	public void profileChangeRebuildsOnTheEdt() throws Exception
	{
		DropListsPlugin plugin = new DropListsPlugin()
		{
			{
				// Normally set by the plugin manager
				injector = DropListsTest.this.injector;
			}
		};
		injector.injectMembers(plugin);
		onEdt(plugin::startUp);
		config.put(DropListsConfig.LISTS_KEY, "[{\"id\":\"a\",\"name\":\"Other profile\",\"itemIds\":[440],\"enabled\":true}]");

		List<Boolean> onEdt = new ArrayList<>();
		((Container) panel.getComponent(0)).addContainerListener(new ContainerAdapter()
		{
			@Override
			public void componentAdded(ContainerEvent e)
			{
				onEdt.add(SwingUtilities.isEventDispatchThread());
			}
		});

		plugin.onProfileChanged(new ProfileChanged());
		settle();
		assertEquals(List.of(true), onEdt);
		assertNotNull(findButton(text -> text.contains("Other profile")));
		assertEquals("Drop", leftClickOption(IRON_ORE));
	}

	@Test
	public void importReportsBadDataAndIgnoresBadItems() throws Exception
	{
		for (String bad : Arrays.asList(null, "", "hello", "{}", "[1]"))
		{
			onEdt(() -> panel.importList(bad));
			assertTrue("no message for " + bad, statusContains("clipboard"));
		}
		assertTrue(manager.getLists().isEmpty());

		onEdt(() -> panel.importList("{\"name\":\"Shared\",\"itemIds\":[440,null,440,12011]}"));
		settle();
		assertEquals(List.of(IRON_ORE, PAYDIRT), manager.getLists().get(0).getItemIds());
		assertEquals("Iron ore, Pay-dirt", itemsText());
		assertFalse(statusContains("clipboard"));
	}

	@Test
	public void editorWaitsForTheClientToStart() throws Exception
	{
		DropList list = createList("Mining", IRON_ORE);
		when(client.getGameState()).thenReturn(GameState.STARTING);
		openEditor("Mining");
		settle();
		assertFalse(itemsArea().isEditable());

		when(client.getGameState()).thenReturn(GameState.LOGIN_SCREEN);
		settle();
		assertTrue(itemsArea().isEditable());
		assertEquals("Iron ore", itemsText());
		assertEquals(List.of(IRON_ORE), list.getItemIds());
	}

	private void addTradeable(int id, String name)
	{
		itemNames.put(id, name);
		ItemPrice price = new ItemPrice();
		price.setId(id);
		price.setName(name);
		prices.add(price);
	}

	private DropList createList(String name, Integer... itemIds) throws Exception
	{
		onEdt(() ->
		{
			DropList list = manager.createList(name);
			manager.updateItems(list.getId(), List.of(), Arrays.asList(itemIds));
			panel.reload();
		});
		return manager.getLists().get(manager.getLists().size() - 1);
	}

	private void openEditor(String name) throws Exception
	{
		onEdt(() -> findButton(text -> text.contains(name)).doClick(0));
	}

	private void back() throws Exception
	{
		onEdt(() -> findButton("<"::equals).doClick(0));
	}

	private void type(String text) throws Exception
	{
		onEdt(() -> itemsArea().setText(text));
	}

	private void blurItems() throws Exception
	{
		onEdt(() ->
		{
			FocusEvent event = new FocusEvent(itemsArea(), FocusEvent.FOCUS_LOST);
			for (FocusListener listener : itemsArea().getFocusListeners())
			{
				listener.focusLost(event);
			}
		});
	}

	private JTextArea itemsArea()
	{
		return find(panel, JTextArea.class, a -> true);
	}

	private String itemsText()
	{
		return itemsArea().getText();
	}

	private boolean statusContains(String text)
	{
		return find(panel, JLabel.class, l -> l.isVisible() && l.getForeground().equals(ColorScheme.PROGRESS_ERROR_COLOR)
			&& l.getText().contains(text)) != null;
	}

	private JButton findButton(Predicate<String> text)
	{
		return find(panel, JButton.class, b -> text.test(buttonText(b)));
	}

	/** The rows on the overview are buttons with labels inside. */
	private static String buttonText(JButton button)
	{
		return button.getText() + Arrays.stream(button.getComponents())
			.map(c -> ((JLabel) c).getText())
			.collect(Collectors.joining(" "));
	}

	private static <T extends Component> T find(Container container, Class<T> type, Predicate<T> filter)
	{
		for (Component child : container.getComponents())
		{
			if (type.isInstance(child) && filter.test(type.cast(child)))
			{
				return type.cast(child);
			}
			if (child instanceof Container)
			{
				T match = find((Container) child, type, filter);
				if (match != null)
				{
					return match;
				}
			}
		}
		return null;
	}

	/** Runs client frames and the EDT until all queued work has landed. */
	private void settle() throws Exception
	{
		for (int i = 0; i < 5; i++)
		{
			clientThread.runFrame();
			onEdt(() -> {});
		}
	}

	private static void onEdt(Runnable r) throws Exception
	{
		SwingUtilities.invokeAndWait(r);
	}

	/** Hovers an inventory item and returns what left-clicking it would do. */
	private String leftClickOption(int itemId)
	{
		Widget widget = mock(Widget.class);
		when(widget.getId()).thenReturn(InterfaceID.Inventory.ITEMS);
		when(widget.getItemId()).thenReturn(itemId);

		String[] options = {"Examine", "Drop", "Use"};
		MenuAction[] types = {MenuAction.CC_OP_LOW_PRIORITY, MenuAction.CC_OP_LOW_PRIORITY, MenuAction.WIDGET_TARGET};
		MenuEntry[] entries = new MenuEntry[options.length];
		for (int i = 0; i < options.length; i++)
		{
			entries[i] = mock(MenuEntry.class);
			when(entries[i].getOption()).thenReturn(options[i]);
			when(entries[i].getType()).thenReturn(types[i]);
			when(entries[i].getWidget()).thenReturn(widget);
		}

		Menu menu = mock(Menu.class);
		when(menu.getMenuEntries()).thenReturn(entries);
		when(client.getMenu()).thenReturn(menu);
		injector.getInstance(MenuEntrySwapService.class).onPostMenuSort(new PostMenuSort());
		return entries[entries.length - 1].getOption();
	}
}

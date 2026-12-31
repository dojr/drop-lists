package com.droplists;

import com.google.gson.Gson;
import com.google.inject.Guice;
import com.google.inject.Injector;
import com.google.inject.Singleton;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.event.ContainerAdapter;
import java.awt.event.ContainerEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Item;
import net.runelite.api.ItemComposition;
import net.runelite.api.ItemContainer;
import net.runelite.api.KeyCode;
import net.runelite.api.Menu;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.MenuOpened;
import net.runelite.api.events.PostMenuSort;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetItem;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.config.ConfigProfile;
import net.runelite.client.config.Keybind;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.ProfileChanged;
import net.runelite.client.game.ItemManager;
import net.runelite.client.input.KeyListener;
import net.runelite.client.input.KeyManager;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.AsyncBufferedImage;
import net.runelite.http.api.item.ItemPrice;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.atMost;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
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
	private static final int PRAYER_POTION_3 = 139;
	private static final int PRAYER_POTION_2 = 141;
	private static final int PRAYER_POTION_1 = 143;
	private static final int DRAGON_DAGGER = 1215;
	private static final int DRAGON_DAGGER_PP = 5698;
	// Untradeable, so the price search does not know it
	private static final int PAYDIRT = 12011;
	private static final int DAMAGED_ARMOUR = 697;
	private static final int UNDROPPABLE = 98765;
	private static final int COSMIC_TALISMAN = 1454;
	private static final int COSMIC_TALISMAN_NOTED = 1455;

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

	private static class FakeConfig implements DropListsConfig
	{
		private boolean paused;

		@Override
		public boolean paused()
		{
			return paused;
		}

		@Override
		public void setPaused(boolean paused)
		{
			this.paused = paused;
		}
	}

	private final Map<Integer, String> itemNames = new HashMap<>();
	private final List<ItemPrice> prices = new ArrayList<>();
	private final Map<String, String> config = new HashMap<>();
	private final FakeClientThread clientThread = new FakeClientThread();
	private final Client client = mock(Client.class);
	private final ItemManager itemManager = mock(ItemManager.class);
	private final ConfigManager configManager = mock(ConfigManager.class);
	private final KeyManager keyManager = mock(KeyManager.class);
	private final DropListsConfig pluginConfig = spy(new FakeConfig());

	private boolean freeWorld;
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
		addTradeable(PRAYER_POTION_2, "Prayer potion(2)");
		addTradeable(PRAYER_POTION_3, "Prayer potion(3)");
		addTradeable(PRAYER_POTION_4, "Prayer potion(4)");
		addTradeable(DRAGON_DAGGER, "Dragon dagger");
		addTradeable(DRAGON_DAGGER_PP, "Dragon dagger(p++)");
		itemNames.put(PAYDIRT, "Pay-dirt");
		itemNames.put(DAMAGED_ARMOUR, "Damaged armour");

		switchProfile(1);
		when(client.getGameState()).thenReturn(GameState.LOGGED_IN);
		when(itemManager.canonicalize(anyInt())).thenAnswer(i ->
			i.<Integer>getArgument(0) == COSMIC_TALISMAN_NOTED ? COSMIC_TALISMAN : i.getArgument(0));
		when(itemManager.getItemComposition(anyInt())).thenAnswer(i ->
		{
			ItemComposition composition = mock(ItemComposition.class);
			int itemId = i.getArgument(0);
			when(composition.getId()).thenReturn(itemId);
			boolean members = itemId == DRAGON_DAGGER || itemId == DRAGON_DAGGER_PP;
			when(composition.getName()).thenReturn(getItemName(itemId) + (members && freeWorld ? " (Members)" : ""));
			when(composition.getMembersName()).thenReturn(getItemName(itemId));
			when(composition.getNote()).thenReturn(itemId == COSMIC_TALISMAN_NOTED ? 799 : -1);
			when(composition.getLinkedNoteId()).thenReturn(itemId == COSMIC_TALISMAN_NOTED ? COSMIC_TALISMAN
				: itemId == COSMIC_TALISMAN ? COSMIC_TALISMAN_NOTED : -1);
			when(composition.getInventoryActions()).thenReturn(new String[]{null,
				members && !freeWorld ? "Wield" : null, null, null,
				itemId == UNDROPPABLE ? "Destroy" : "Drop"});
			return composition;
		});
		when(itemManager.search(anyString())).thenAnswer(i ->
		{
			String query = i.<String>getArgument(0).toLowerCase();
			return prices.stream().filter(p -> p.getName().toLowerCase().contains(query)).collect(Collectors.toList());
		});
		when(itemManager.getImage(anyInt())).thenAnswer(i -> new AsyncBufferedImage(clientThread, 36, 32, BufferedImage.TYPE_INT_ARGB));
		when(configManager.getConfiguration(anyString(), anyString())).thenAnswer(i -> config.get(i.<String>getArgument(1)));
		doAnswer(i -> config.put(i.getArgument(1), i.getArgument(2)))
			.when(configManager).setConfiguration(anyString(), anyString(), any(String.class));

		injector = Guice.createInjector(binder ->
		{
			binder.bind(Client.class).toInstance(client);
			binder.bind(ClientThread.class).toInstance(clientThread);
			binder.bind(ItemManager.class).toInstance(itemManager);
			binder.bind(ConfigManager.class).toInstance(configManager);
			binder.bind(DropListsConfig.class).toInstance(pluginConfig);
			binder.bind(KeyManager.class).toInstance(keyManager);
			binder.bind(OverlayManager.class).toInstance(mock(OverlayManager.class));
			binder.bind(ClientToolbar.class).toInstance(mock(ClientToolbar.class));
			binder.bind(ScheduledExecutorService.class).toInstance(mock(ScheduledExecutorService.class));
			binder.bind(EventBus.class).toInstance(mock(EventBus.class));
			binder.bind(Gson.class).toInstance(new Gson());
			// Share the panel between the plugin and the test
			binder.bind(DropListsPanel.class).in(Singleton.class);
		});
		manager = injector.getInstance(DropListManager.class);
		SwingUtilities.invokeAndWait(() ->
		{
			manager.load();
			panel = injector.getInstance(DropListsPanel.class);
		});
	}

	private void switchProfile(long id)
	{
		ConfigProfile profile = mock(ConfigProfile.class);
		when(profile.getId()).thenReturn(id);
		when(configManager.getProfile()).thenReturn(profile);
	}

	@Test
	public void editorShowsTheItemsAndLeavingKeepsThem() throws Exception
	{
		DropList list = createList("Mining", IRON_ORE, PAYDIRT);
		openEditor("Mining");
		settle();
		assertEquals(List.of("Iron ore", "Pay-dirt"), rows());

		back();
		settle();
		assertEquals(List.of(IRON_ORE, PAYDIRT), list.getItemIds());
	}

	@Test
	public void newListIsEnabledAndReadyToBeNamed() throws Exception
	{
		onEdt(() -> findButton("New list"::equals).doClick(0));
		settle();
		DropList list = manager.getLists().get(0);
		assertTrue(list.isEnabled());
		assertEquals("New list", nameField().getSelectedText());

		add("Iron ore");
		assertEquals("Drop", leftClickOption(IRON_ORE));
	}

	@Test
	public void searchingListsBestMatchesFirst() throws Exception
	{
		createList("Junk", COPPER_ORE);
		openEditor("Junk");
		settle();
		search("coal");
		assertEquals(List.of("Coal", "Coal bag", "Coal fragment"), rows().subList(0, 3));
		assertTrue(rows().contains("Ground charcoal"));

		search("");
		assertEquals(List.of("Copper ore"), rows());
	}

	@Test
	public void clickingAResultAddsAndRemovesIt() throws Exception
	{
		DropList list = createList("Junk", IRON_ORE);
		openEditor("Junk");
		settle();
		search("dragon dagger");
		clickRow("Dragon dagger(p++)", "+");
		assertEquals(List.of(IRON_ORE, DRAGON_DAGGER_PP), list.getItemIds());
		assertEquals("dragon dagger", searchField().getText());

		clickRow("Dragon dagger(p++)", "×");
		assertEquals(List.of(IRON_ORE), list.getItemIds());
	}

	@Test
	public void removingAnItemFromTheList() throws Exception
	{
		DropList list = createList("Mining", IRON_ORE, PAYDIRT);
		openEditor("Mining");
		settle();
		clickRow("Iron ore", "×");
		assertEquals(List.of("Pay-dirt"), rows());
		assertEquals(List.of(PAYDIRT), list.getItemIds());
	}

	@Test
	public void enterAddsAnExactNameAndClearsTheSearch() throws Exception
	{
		DropList list = createList("Junk", IRON_ORE);
		openEditor("Junk");
		settle();
		add("damaged armour");
		assertEquals(List.of(IRON_ORE, DAMAGED_ARMOUR), list.getItemIds());
		assertEquals(List.of("Iron ore", "Damaged armour"), rows());
		assertEquals("", searchField().getText());
	}

	@Test
	public void enterAddsTheOnlyResult() throws Exception
	{
		DropList list = createList("Junk");
		openEditor("Junk");
		settle();
		add("damaged armo");
		assertEquals(List.of(DAMAGED_ARMOUR), list.getItemIds());
	}

	@Test
	public void enterDoesNotGuessBetweenResults() throws Exception
	{
		DropList list = createList("Junk");
		openEditor("Junk");
		settle();
		add("dragon dag");
		assertTrue(list.getItemIds().isEmpty());
		assertTrue(statusContains("no item is called: dragon dag."));
		assertEquals("dragon dag", searchField().getText());

		// Typing on clears the message
		search("dragon dagger");
		assertFalse(statusContains(""));
	}

	@Test
	public void severalNamesCanBePasted() throws Exception
	{
		DropList list = createList("Mining");
		openEditor("Mining");
		settle();
		add("tin ore, Copper oer, iron ORE, null");
		assertEquals(List.of(IRON_ORE, TIN_ORE), list.getItemIds());
		// What was not found stays to be corrected
		assertEquals("Copper oer, null", searchField().getText());
		assertTrue(statusContains("Copper oer, null."));
	}

	@Test
	public void longReportsAreShortened() throws Exception
	{
		createList("Mining");
		openEditor("Mining");
		settle();
		add("x1, x2, x3, x4, x5, x6, x7");
		assertTrue(statusContains("x1, x2, x3, x4, x5 and 2 more"));
	}

	@Test
	public void wildcardAddsEveryVersion() throws Exception
	{
		DropList list = createList("Junk");
		openEditor("Junk");
		settle();
		search("prayer potion(*), zzz*");
		assertEquals(List.of("Prayer potion(1)", "Prayer potion(2)", "Prayer potion(3)", "Prayer potion(4)"), rows());

		add("prayer potion(*), zzz*");
		assertEquals(List.of(PRAYER_POTION_1, PRAYER_POTION_2, PRAYER_POTION_3, PRAYER_POTION_4), list.getItemIds());
		assertEquals("zzz*", searchField().getText());
	}

	@Test
	public void wildcardThatMatchesTooMuchAddsNothing() throws Exception
	{
		DropList list = createList("Junk");
		openEditor("Junk");
		settle();
		add("*");
		assertTrue(list.getItemIds().isEmpty());
		assertTrue(statusContains("can be added at once"));
	}

	@Test
	public void oneNameCoversEveryUntradeableItemWithThatName() throws Exception
	{
		List<Integer> sameName = injector.getInstance(ItemNames.class).find("graceful hood");
		assertTrue(sameName.size() > 1);

		DropList list = createList("Junk", IRON_ORE);
		openEditor("Junk");
		settle();
		add("graceful hood");
		assertEquals(List.of("Iron ore", "Graceful hood"), rows());
		assertEquals(sameName, list.getItemIds().subList(1, list.getItemIds().size()));

		clickRow("Graceful hood", "×");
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
	public void leavingDuringLookupStillAddsToTheRightList() throws Exception
	{
		DropList first = createList("First", IRON_ORE);
		DropList second = createList("Second", COPPER_ORE);
		openEditor("First");
		settle();
		search("Tin ore");
		pressEnter();
		back();
		openEditor("Second");
		settle();
		assertEquals(List.of(IRON_ORE, TIN_ORE), first.getItemIds());
		assertEquals(List.of(COPPER_ORE), second.getItemIds());
		assertEquals(List.of("Copper ore"), rows());
	}

	@Test
	public void overviewCountsUpdateAfterPendingAdd() throws Exception
	{
		createList("Mining", IRON_ORE);
		openEditor("Mining");
		settle();
		search("Tin ore");
		pressEnter();
		back();
		settle();
		assertNotNull(findButton(text -> text.contains("2 items")));
	}

	@Test
	public void itemsNewerThanTheBundledListAreFoundInTheInventory() throws Exception
	{
		int newItem = 99999;
		itemNames.put(newItem, "Brand new item");
		DropList list = createList("Mining", IRON_ORE);
		openEditor("Mining");
		settle();
		add("brand new item");
		assertEquals(List.of(IRON_ORE), list.getItemIds());

		ItemContainer inventory = mock(ItemContainer.class);
		when(inventory.getItems()).thenReturn(new Item[]{new Item(-1, 0), new Item(newItem, 1)});
		when(client.getItemContainer(InventoryID.INV)).thenReturn(inventory);
		add("brand new item");
		assertEquals(List.of(IRON_ORE, newItem), list.getItemIds());
		assertFalse(statusContains(""));
	}

	@Test
	public void inventoryAddAndRemoveUpdateTheOpenList() throws Exception
	{
		DropList list = createList("Mining", IRON_ORE);
		openEditor("Mining");
		settle();

		panel.addItem(list.getId(), PAYDIRT);
		settle();
		assertEquals(List.of(IRON_ORE, PAYDIRT), list.getItemIds());
		assertEquals(List.of("Iron ore", "Pay-dirt"), rows());

		panel.removeItem(list.getId(), IRON_ORE);
		settle();
		assertEquals(List.of(PAYDIRT), list.getItemIds());
		assertEquals(List.of("Pay-dirt"), rows());
	}

	@Test
	public void renamingIsSavedWhenThePanelCloses() throws Exception
	{
		DropList list = createList("Mining", IRON_ORE);
		openEditor("Mining");
		settle();
		onEdt(() ->
		{
			nameField().setText("Ores");
			panel.onDeactivate();
		});
		assertEquals("Ores", list.getName());
	}

	@Test
	public void unchangedListIsNotWritten() throws Exception
	{
		createList("Mining", IRON_ORE, PAYDIRT);
		openEditor("Mining");
		settle();
		clearInvocations(configManager);
		add("Iron ore");
		back();
		settle();
		verify(configManager, never()).setConfiguration(anyString(), anyString(), any(String.class));
	}

	@Test
	public void iconsAreOnlyLoadedWhenShown() throws Exception
	{
		Integer[] itemIds = new Integer[200];
		Arrays.setAll(itemIds, i -> 1000 + i);
		Arrays.stream(itemIds).forEach(id -> itemNames.put(id, "Item " + id));
		createList("Long", itemIds);
		openEditor("Long");
		settle();
		assertEquals(200, rows().size());

		onEdt(() ->
		{
			panel.setSize(225, 600);
			layOut(panel);
			panel.paint(new BufferedImage(225, 600, BufferedImage.TYPE_INT_ARGB).createGraphics());
		});
		verify(itemManager, atLeast(5)).getImage(anyInt());
		verify(itemManager, atMost(20)).getImage(anyInt());
	}

	@Test
	public void deletingCanBeUndone() throws Exception
	{
		DropList first = createList("First", IRON_ORE);
		DropList second = createList("Second", COPPER_ORE);
		assertEquals("Drop", leftClickOption(IRON_ORE));

		onEdt(() -> menuItem("First", "Delete list").doClick(0));
		assertEquals(List.of(second), manager.getLists());
		assertEquals("Use", leftClickOption(IRON_ORE));
		assertNull(findButton(text -> text.contains("First")));

		onEdt(() -> findButton("Undo"::equals).doClick(0));
		assertEquals(List.of(first, second), manager.getLists());
		assertEquals("Drop", leftClickOption(IRON_ORE));
		assertNotNull(findButton(text -> text.contains("First")));
		assertNull(findButton("Undo"::equals));
	}

	@Test
	public void messagesCanBeDismissed() throws Exception
	{
		createList("First", IRON_ORE);
		DropList second = createList("Second", COPPER_ORE);
		onEdt(() -> menuItem("First", "Delete list").doClick(0));
		dismissMessage();
		assertNull(findButton("Undo"::equals));
		assertEquals(List.of(second), manager.getLists());

		onEdt(() -> find(panel, ListsView.class, v -> true).importList("hello"));
		assertTrue(statusContains("clipboard"));
		dismissMessage();
		assertFalse(statusContains(""));

		// Leaves what was typed to be corrected
		openEditor("Second");
		settle();
		add("Copper oer");
		assertTrue(statusContains("Copper oer"));
		dismissMessage();
		assertFalse(statusContains(""));
		assertEquals("Copper oer", searchField().getText());
		assertEquals(List.of(COPPER_ORE), second.getItemIds());
	}

	@Test
	public void draggingReordersWithoutOpeningTheList() throws Exception
	{
		DropList a = createList("Aaa");
		DropList b = createList("Bbb");
		DropList c = createList("Ccc");
		onEdt(() ->
		{
			panel.setSize(225, 600);
			layOut(panel);

			JButton button = findButton(text -> text.contains("Aaa"));
			mouse(button, MouseEvent.MOUSE_PRESSED, 0);
			for (int y = 2; y <= 25; y++)
			{
				// The row moves along with the mouse
				int rowOffset = button.getParent().getY();
				mouse(button, MouseEvent.MOUSE_DRAGGED, y - rowOffset);
				layOut(panel);
			}
			mouse(button, MouseEvent.MOUSE_RELEASED, 0);
		});
		assertEquals(List.of(b, a, c), manager.getLists());
		assertNull(panel.getSelectedListId());
		assertTrue(config.get(DropListsConfig.LISTS_KEY).indexOf("Bbb") < config.get(DropListsConfig.LISTS_KEY).indexOf("Aaa"));

		// A plain click still opens it
		onEdt(() ->
		{
			JButton button = findButton(text -> text.contains("Aaa"));
			mouse(button, MouseEvent.MOUSE_PRESSED, 0);
			mouse(button, MouseEvent.MOUSE_RELEASED, 0);
		});
		assertEquals(a.getId(), panel.getSelectedListId());
	}

	@Test
	public void valuableItemsAreMarkedInTheEditor() throws Exception
	{
		when(itemManager.getItemPrice(DRAGON_DAGGER)).thenReturn(1_250_000L);
		when(itemManager.getItemPrice(IRON_ORE)).thenReturn(99_999L);
		createList("Junk", IRON_ORE, DRAGON_DAGGER);
		openEditor("Junk");
		settle();
		assertNotNull(find(panel, JLabel.class, l -> "1.25M gp".equals(l.getText())));
		assertNotNull(findItemRow("Dragon dagger").getBorder());
		assertNull(find(panel, JLabel.class, l -> l.getText().startsWith("99")));
		assertNull(findItemRow("Iron ore").getBorder());

		// Turned off
		back();
		when(pluginConfig.valueWarning()).thenReturn(0);
		openEditor("Junk");
		settle();
		assertNull(find(panel, JLabel.class, l -> l.getText().endsWith(" gp")));
		assertNull(findItemRow("Dragon dagger").getBorder());
	}

	@Test
	public void itemsThatDropAreHighlighted() throws Exception
	{
		DropList list = createList("Mining", IRON_ORE);
		assertEquals(pluginConfig.highlightColor(), highlight(IRON_ORE, 1));
		assertNull(highlight(COPPER_ORE, 1));

		// Has no Drop option to swap
		createList("Quest", UNDROPPABLE);
		assertNull(highlight(UNDROPPABLE, 1));

		// The whole stack counts
		when(itemManager.getItemPrice(IRON_ORE)).thenReturn(100L);
		assertEquals(pluginConfig.highlightColor(), highlight(IRON_ORE, 999));
		assertEquals(pluginConfig.valuableColor(), highlight(IRON_ORE, 1000));

		onEdt(() -> manager.setListEnabled(list.getId(), false));
		assertNull(highlight(IRON_ORE, 1));

		onEdt(() -> manager.setListEnabled(list.getId(), true));
		when(pluginConfig.highlightItems()).thenReturn(false);
		assertNull(highlight(IRON_ORE, 1));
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

		onEdt(() -> manager.setListEnabled(list.getId(), false));
		assertEquals("Use", leftClickOption(PRAYER_POTION_1));
	}

	@Test
	public void notedItemAddedFromTheInventoryIsDropped() throws Exception
	{
		DropListsPlugin plugin = startPlugin();
		DropList list = createList("Junk", IRON_ORE);
		openEditor("Junk");
		settle();
		assertEquals("Use", leftClickOption(COSMIC_TALISMAN_NOTED));
		assertNull(highlight(COSMIC_TALISMAN_NOTED, 5));

		openInventoryMenu(plugin, COSMIC_TALISMAN_NOTED).click("Add to drop list");
		settle();
		assertEquals(List.of("Iron ore", "Cosmic talisman"), rows());
		assertTrue(notedBox("Cosmic talisman").isSelected());
		assertEquals("Drop", leftClickOption(COSMIC_TALISMAN_NOTED));
		assertEquals("Drop", leftClickOption(COSMIC_TALISMAN));
		assertEquals(pluginConfig.highlightColor(), highlight(COSMIC_TALISMAN_NOTED, 5));

		// Removing the noted item keeps the un-noted one
		openInventoryMenu(plugin, COSMIC_TALISMAN_NOTED).click("Remove from drop list");
		settle();
		assertEquals(List.of(IRON_ORE, COSMIC_TALISMAN), list.getItemIds());
		assertFalse(notedBox("Cosmic talisman").isSelected());
		assertEquals("Use", leftClickOption(COSMIC_TALISMAN_NOTED));
		assertEquals("Drop", leftClickOption(COSMIC_TALISMAN));
		assertNull(highlight(COSMIC_TALISMAN_NOTED, 5));

		// Removing the un-noted item removes both
		openInventoryMenu(plugin, COSMIC_TALISMAN_NOTED).click("Add to drop list");
		settle();
		openInventoryMenu(plugin, COSMIC_TALISMAN).click("Remove from drop list");
		settle();
		assertEquals(List.of("Iron ore"), rows());
		assertEquals("Use", leftClickOption(COSMIC_TALISMAN_NOTED));
	}

	@Test
	public void notedItemsAreOnlyDroppedWhenTicked() throws Exception
	{
		DropList list = createList("Junk", IRON_ORE, COSMIC_TALISMAN);
		openEditor("Junk");
		settle();
		assertNull("has no noted form", notedBox("Iron ore"));
		assertFalse(notedBox("Cosmic talisman").isSelected());
		assertEquals("Drop", leftClickOption(COSMIC_TALISMAN));
		assertEquals("Use", leftClickOption(COSMIC_TALISMAN_NOTED));

		onEdt(() -> notedBox("Cosmic talisman").doClick(0));
		assertTrue(notedBox("Cosmic talisman").isSelected());
		assertEquals("Drop", leftClickOption(COSMIC_TALISMAN_NOTED));

		// It is saved and shared, and still counts as one item
		String shared = manager.exportList(list);
		onEdt(manager::load);
		assertEquals("Drop", leftClickOption(COSMIC_TALISMAN_NOTED));
		back();
		assertNotNull(findButton(text -> text.contains("2 items")));
		onEdt(() -> find(panel, ListsView.class, v -> true).importList(shared));
		settle();
		assertTrue(notedBox("Cosmic talisman").isSelected());

		onEdt(() -> notedBox("Cosmic talisman").doClick(0));
		assertFalse(notedBox("Cosmic talisman").isSelected());
		assertEquals(List.of("Iron ore", "Cosmic talisman"), rows());
	}

	@Test
	public void listsFromOlderVersionsDoNotDropNotedItems() throws Exception
	{
		config.put(DropListsConfig.LISTS_KEY,
			"[{\"id\":\"a\",\"name\":\"Old\",\"itemIds\":[1454],\"enabled\":true}]");
		onEdt(() ->
		{
			manager.load();
			panel.reload();
		});
		assertEquals("Drop", leftClickOption(COSMIC_TALISMAN));
		assertEquals("Use", leftClickOption(COSMIC_TALISMAN_NOTED));

		openEditor("Old");
		settle();
		onEdt(() -> notedBox("Cosmic talisman").doClick(0));
		assertEquals("Drop", leftClickOption(COSMIC_TALISMAN_NOTED));
	}

	@Test
	public void notedCannotBeTickedForValuableItems() throws Exception
	{
		when(itemManager.getItemPrice(COSMIC_TALISMAN)).thenReturn(1_250_000L);
		createList("Junk", COSMIC_TALISMAN);
		openEditor("Junk");
		settle();
		assertNull(notedBox("Cosmic talisman"));
	}

	@Test
	public void profileChangeRebuildsOnTheEdt() throws Exception
	{
		DropListsPlugin plugin = startPlugin();
		config.put(DropListsConfig.LISTS_KEY, "[{\"id\":\"a\",\"name\":\"Other profile\",\"itemIds\":[440,null],\"enabled\":true}]");

		List<Boolean> onEdt = new ArrayList<>();
		((Container) panel.getComponent(0)).addContainerListener(new ContainerAdapter()
		{
			@Override
			public void componentAdded(ContainerEvent e)
			{
				onEdt.add(SwingUtilities.isEventDispatchThread());
			}
		});

		switchProfile(2);
		plugin.onProfileChanged(new ProfileChanged());
		settle();
		assertEquals(List.of(true), onEdt);
		assertNotNull(findButton(text -> text.contains("Other profile")));
		assertEquals("Drop", leftClickOption(IRON_ORE));
	}

	@Test
	public void changesDuringAProfileSwitchDoNotOverwriteTheNewProfile() throws Exception
	{
		DropListsPlugin plugin = startPlugin();
		DropList list = createList("Old profile", IRON_ORE);
		String newLists = "[{\"id\":\"a\",\"name\":\"New profile\",\"itemIds\":[438],\"enabled\":true}]";
		switchProfile(2);
		config.put(DropListsConfig.LISTS_KEY, newLists);

		panel.addItem(list.getId(), PAYDIRT);
		settle();
		assertEquals(newLists, config.get(DropListsConfig.LISTS_KEY));

		plugin.onProfileChanged(new ProfileChanged());
		settle();
		assertEquals("New profile", manager.getLists().get(0).getName());

		// Saves again from here on
		createList("Another");
		assertTrue(config.get(DropListsConfig.LISTS_KEY).contains("New profile"));
		assertTrue(config.get(DropListsConfig.LISTS_KEY).contains("Another"));
	}

	@Test
	public void resettingTheSettingsTurnsListsBackOnRightAway() throws Exception
	{
		DropListsPlugin plugin = startPlugin();
		createList("Mining", IRON_ORE);
		onEdt(() -> panel.setPaused(true));
		assertEquals("Use", leftClickOption(IRON_ORE));

		pluginConfig.setPaused(false);
		ConfigChanged event = new ConfigChanged();
		event.setGroup(DropListsConfig.CONFIG_GROUP);
		event.setKey(DropListsConfig.PAUSED_KEY);
		plugin.onConfigChanged(event);
		settle();
		assertEquals("Drop", leftClickOption(IRON_ORE));
		assertNull(find(panel, JLabel.class, l -> l.getText().contains("all off")));
	}

	@Test
	public void doubleClickingOnlyRemovesOneItem() throws Exception
	{
		DropList list = createList("Mining", IRON_ORE, PAYDIRT, COPPER_ORE);
		openEditor("Mining");
		settle();
		for (int clickCount = 1; clickCount <= 2; clickCount++)
		{
			// Posted as the real thing, on whichever row is at the top by then
			JButton button = find(findRows().get(0), JButton.class, b -> true);
			for (int id : new int[]{MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED})
			{
				int modifiers = id == MouseEvent.MOUSE_PRESSED ? InputEvent.BUTTON1_DOWN_MASK : 0;
				onEdt(() -> button.setSize(24, 32));
				Toolkit.getDefaultToolkit().getSystemEventQueue().postEvent(
					new MouseEvent(button, id, 0, modifiers, 5, 5, clickCount, false, MouseEvent.BUTTON1));
			}
			settle();
		}
		assertEquals(List.of(PAYDIRT, COPPER_ORE), list.getItemIds());
	}

	@Test
	public void oneNameCoversEveryTradeableItemWithThatName() throws Exception
	{
		addTradeable(6335, "Tribal mask");
		addTradeable(6337, "Tribal mask");
		addTradeable(6339, "Tribal mask");
		DropList list = createList("Junk");
		openEditor("Junk");
		settle();
		add("tribal mask");
		assertEquals(List.of(6335, 6337, 6339), list.getItemIds());
		assertEquals(List.of("Tribal mask"), rows());
	}

	@Test
	public void inventoryMenuOffersEveryListWhileShiftIsHeld() throws Exception
	{
		DropListsPlugin plugin = startPlugin();
		DropList first = createList("First", IRON_ORE);
		DropList second = createList("Second <3", COPPER_ORE);

		assertEquals(List.of(), openInventoryMenu(plugin, IRON_ORE).getOptions());

		when(client.isKeyPressed(KeyCode.KC_SHIFT)).thenReturn(true);
		assertEquals(List.of("Drop lists", "> Remove from First", "> Add to Second <lt>3"),
			openInventoryMenu(plugin, IRON_ORE).getOptions());

		openInventoryMenu(plugin, IRON_ORE).click("> Add to Second <lt>3");
		openInventoryMenu(plugin, IRON_ORE).click("> Remove from First");
		settle();
		assertEquals(List.of(), first.getItemIds());
		assertEquals(List.of(COPPER_ORE, IRON_ORE), second.getItemIds());
		assertNotNull(findButton(text -> text.contains("Second <3 2 items")));
	}

	@Test
	public void inventoryMenuOffersTheOpenListWithoutShift() throws Exception
	{
		DropListsPlugin plugin = startPlugin();
		DropList list = createList("First", IRON_ORE);
		openEditor("First");
		settle();
		assertEquals(List.of("Remove from drop list"), openInventoryMenu(plugin, IRON_ORE).getOptions());
		openInventoryMenu(plugin, PAYDIRT).click("Add to drop list");
		settle();
		assertEquals(List.of(IRON_ORE, PAYDIRT), list.getItemIds());
		assertEquals(List.of("Iron ore", "Pay-dirt"), rows());

		when(pluginConfig.menuNeedsShift()).thenReturn(false);
		assertEquals(List.of("Remove from drop list", "Drop lists", "> Remove from First"),
			openInventoryMenu(plugin, IRON_ORE).getOptions());
	}

	@Test
	public void allListsCanBeTurnedOffAndBackOn() throws Exception
	{
		createList("On", IRON_ORE);
		DropList off = createList("Off", COPPER_ORE);
		onEdt(() -> manager.setListEnabled(off.getId(), false));

		onEdt(() -> find(panel, JCheckBox.class, b -> true).doClick(0));
		assertEquals("Use", leftClickOption(IRON_ORE));
		assertNotNull(find(panel, JLabel.class, l -> l.getText().equals("Drop Lists (all off)")));

		// Stays off after a restart, and for new lists
		onEdt(manager::load);
		createList("New", TIN_ORE);
		assertEquals("Use", leftClickOption(IRON_ORE));
		assertEquals("Use", leftClickOption(TIN_ORE));

		onEdt(() -> find(panel, JCheckBox.class, b -> true).doClick(0));
		assertEquals("Drop", leftClickOption(IRON_ORE));
		assertEquals("Use", leftClickOption(COPPER_ORE));
	}

	@Test
	public void hotkeyTogglesAllLists() throws Exception
	{
		when(pluginConfig.toggleHotkey()).thenReturn(new Keybind(KeyEvent.VK_F6, 0));
		startPlugin();
		ArgumentCaptor<KeyListener> listener = ArgumentCaptor.forClass(KeyListener.class);
		verify(keyManager).registerKeyListener(listener.capture());
		createList("Mining", IRON_ORE);
		openEditor("Mining");
		settle();

		KeyEvent press = keyEvent(KeyEvent.KEY_PRESSED, KeyEvent.VK_F6);
		KeyEvent release = keyEvent(KeyEvent.KEY_RELEASED, KeyEvent.VK_F6);
		listener.getValue().keyPressed(press);
		listener.getValue().keyReleased(release);
		settle();
		assertEquals("Use", leftClickOption(IRON_ORE));
		assertNotNull(find(panel, JLabel.class, l -> l.getText().equals("All lists are off")));
		verify(client).addChatMessage(any(), anyString(), eq("Drop lists are now off."), any());

		listener.getValue().keyPressed(press);
		settle();
		assertEquals("Drop", leftClickOption(IRON_ORE));
		verify(client).addChatMessage(any(), anyString(), eq("Drop lists are now on."), any());
	}

	@Test
	public void dropListsTakesPriorityOverOtherSwappersExceptShiftClick() throws Exception
	{
		createList("Junk", DRAGON_DAGGER);

		Widget widget = mock(Widget.class);
		when(widget.getId()).thenReturn(InterfaceID.Inventory.ITEMS);
		when(widget.getItemId()).thenReturn(DRAGON_DAGGER);

		MenuEntry examine = mock(MenuEntry.class);
		when(examine.getOption()).thenReturn("Examine");
		when(examine.getType()).thenReturn(MenuAction.CC_OP_LOW_PRIORITY);
		when(examine.getWidget()).thenReturn(widget);

		MenuEntry drop = mock(MenuEntry.class);
		when(drop.getOption()).thenReturn("Drop");
		when(drop.getType()).thenReturn(MenuAction.CC_OP_LOW_PRIORITY);
		when(drop.isDeprioritized()).thenReturn(true);
		when(drop.getWidget()).thenReturn(widget);

		MenuEntry wield = mock(MenuEntry.class);
		when(wield.getOption()).thenReturn("Wield");
		when(wield.getType()).thenReturn(MenuAction.CC_OP);
		when(wield.getWidget()).thenReturn(widget);

		MenuEntry use = mock(MenuEntry.class);
		when(use.getOption()).thenReturn("Use");
		when(use.getType()).thenReturn(MenuAction.WIDGET_TARGET);
		when(use.getWidget()).thenReturn(widget);

		MenuEntry[] entries = {examine, drop, wield, use};
		Menu menu = mock(Menu.class);
		when(menu.getMenuEntries()).thenReturn(entries);
		when(client.getMenu()).thenReturn(menu);

		// A default-priority swapper (like Menu Entry Swapper) swaps Wield to left-click
		Object fakeSwapper = new Object()
		{
			@Subscribe
			public void onPostMenuSort(PostMenuSort event)
			{
				MenuEntry[] current = client.getMenu().getMenuEntries();
				for (int i = 0; i < current.length - 1; i++)
				{
					if ("Wield".equals(current[i].getOption()))
					{
						MenuEntry top = current[current.length - 1];
						current[current.length - 1] = current[i];
						current[i] = top;
						break;
					}
				}
			}
		};

		EventBus realBus = new EventBus();
		realBus.register(fakeSwapper);
		realBus.register(injector.getInstance(MenuEntrySwapService.class));
		realBus.post(new PostMenuSort());

		assertEquals("Drop", entries[entries.length - 1].getOption());
		verify(drop).setType(MenuAction.CC_OP);
		verify(drop).setDeprioritized(false);

		// Holding Shift lets Shift-click swaps win instead of forcing Drop
		when(client.isKeyPressed(KeyCode.KC_SHIFT)).thenReturn(true);
		realBus.post(new PostMenuSort());
		assertEquals("Wield", entries[entries.length - 1].getOption());
		when(client.isKeyPressed(KeyCode.KC_SHIFT)).thenReturn(false);

		// The lists view displays the priority reminder at the top
		assertNotNull(find(panel, JLabel.class, l -> l.getText().contains("priority") && l.getText().contains("Disable")));
	}

	@Test
	public void namesOfMembersItemsAreTheSameOnFreeWorlds() throws Exception
	{
		freeWorld = true;
		createList("Junk", DRAGON_DAGGER);
		openEditor("Junk");
		settle();
		assertEquals(List.of("Dragon dagger"), rows());
	}

	@Test
	public void quickChangesDoNotHideItems() throws Exception
	{
		DropList list = createList("Junk", IRON_ORE);
		openEditor("Junk");
		settle();

		// Two items are added before the first is loaded, and one removed before the reload that causes
		onEdt(() -> panel.updateItems(list.getId(), List.of(), List.of(COPPER_ORE)));
		onEdt(() -> panel.updateItems(list.getId(), List.of(), List.of(TIN_ORE)));
		clientThread.runFrame();
		onEdt(() -> {});
		onEdt(() -> panel.updateItems(list.getId(), List.of(IRON_ORE), List.of()));
		settle();
		assertEquals(List.of("Copper ore", "Tin ore"), rows());
	}

	private JPanel findItemRow(String name) throws Exception
	{
		JPanel[] found = new JPanel[1];
		onEdt(() ->
		{
			for (Container row : findRows())
			{
				if (find(row, JLabel.class, l -> true).getText().equals(name))
				{
					found[0] = (JPanel) row;
					return;
				}
			}
			throw new AssertionError("No row for " + name);
		});
		return found[0];
	}

	@Test
	public void importReportsBadDataAndIgnoresBadItems() throws Exception
	{
		for (String bad : Arrays.asList(null, "", "hello", "{}", "[1]"))
		{
			onEdt(() -> find(panel, ListsView.class, v -> true).importList(bad));
			assertTrue("no message for " + bad, statusContains("clipboard"));
		}
		assertTrue(manager.getLists().isEmpty());

		onEdt(() -> find(panel, ListsView.class, v -> true).importList("{\"name\":\"Shared\",\"itemIds\":[440,null,440,12011]}"));
		settle();
		assertEquals(List.of(IRON_ORE, PAYDIRT), manager.getLists().get(0).getItemIds());
		assertEquals(List.of("Iron ore", "Pay-dirt"), rows());
		assertFalse(statusContains("clipboard"));
	}

	@Test
	public void importSupportsCommaSeparatedItemNames() throws Exception
	{
		onEdt(() -> find(panel, ListsView.class, v -> true).importList("tin ore, \n iron ORE , Pay-dirt, Copper oer"));
		settle();
		assertEquals(1, manager.getLists().size());
		DropList imported = manager.getLists().get(0);
		assertEquals("Imported list", imported.getName());
		assertFalse(imported.isEnabled());
		assertEquals(List.of(IRON_ORE, PAYDIRT, TIN_ORE), imported.getItemIds());
		assertEquals(List.of("Iron ore", "Pay-dirt", "Tin ore"), rows());
		assertEquals("Imported list", nameField().getSelectedText());
		assertTrue(statusContains("Copper oer"));

		back();
		onEdt(() -> find(panel, ListsView.class, v -> true).importList("prayer potion(*)"));
		settle();
		assertEquals(2, manager.getLists().size());
		assertEquals(List.of(PRAYER_POTION_1, PRAYER_POTION_2, PRAYER_POTION_3, PRAYER_POTION_4),
			manager.getLists().get(1).getItemIds());
		assertFalse(statusContains(""));

		// Huge wildcards are rejected without creating a list
		back();
		onEdt(() -> find(panel, ListsView.class, v -> true).importList("*"));
		assertEquals(2, manager.getLists().size());
		assertTrue(statusContains("can be added at once"));
	}

	@Test
	public void importFiltersOutItemsAboveValueThreshold() throws Exception
	{
		when(itemManager.getItemPrice(DRAGON_DAGGER)).thenReturn(1_250_000L);
		when(itemManager.getItemPrice(IRON_ORE)).thenReturn(500L);

		// Comma-separated import with only valuable items does not create an empty list
		onEdt(() -> find(panel, ListsView.class, v -> true).importList("Dragon dagger"));
		settle();
		assertTrue(manager.getLists().isEmpty());
		assertTrue(statusContains("100,000 gp value threshold: Dragon dagger"));

		// Comma-separated import with a mix creates the list with allowed items and reports blocked ones
		onEdt(() -> find(panel, ListsView.class, v -> true).importList("Iron ore, Dragon dagger, Copper oer"));
		settle();
		assertEquals(1, manager.getLists().size());
		assertEquals(List.of(IRON_ORE), manager.getLists().get(0).getItemIds());
		assertEquals(List.of("Iron ore"), rows());
		assertTrue(statusContains("Dragon dagger"));
		assertTrue(statusContains("Copper oer"));

		// JSON import also filters out items at or above the value threshold
		back();
		onEdt(() -> find(panel, ListsView.class, v -> true).importList(
			"{\"name\":\"Shared\",\"itemIds\":[440,1215,12011]}"));
		settle();
		assertEquals(2, manager.getLists().size());
		assertEquals("Shared", manager.getLists().get(1).getName());
		assertEquals(List.of(IRON_ORE, PAYDIRT), manager.getLists().get(1).getItemIds());
		assertTrue(statusContains("100,000 gp value threshold: Dragon dagger"));
	}

	@Test
	public void valuableSearchResultsShowRedOutlineTooltipAndCannotBeAdded() throws Exception
	{
		DropListsPlugin plugin = startPlugin();
		when(itemManager.getItemPrice(DRAGON_DAGGER)).thenReturn(1_250_000L);
		when(itemManager.getItemPrice(DRAGON_DAGGER_PP)).thenReturn(99_999L);
		DropList list = createList("Junk", IRON_ORE);
		openEditor("Junk");
		settle();

		search("dragon dagger");
		settle();

		JPanel blockedRow = findItemRow("Dragon dagger");
		assertNotNull(blockedRow.getBorder());
		assertNotNull(find(blockedRow, JLabel.class, l -> "1.25M gp".equals(l.getText())));
		assertTrue(blockedRow.getToolTipText().contains("1,250,000 gp"));
		assertTrue(blockedRow.getToolTipText().contains("Cannot be added"));
		assertTrue(blockedRow.getToolTipText().contains("100,000 gp"));

		JButton blockedButton = find(blockedRow, JButton.class, b -> "+".equals(b.getText()));
		assertFalse(blockedButton.isEnabled());
		assertEquals(blockedRow.getToolTipText(), blockedButton.getToolTipText());

		// Clicking the button or row does not add it
		onEdt(() ->
		{
			blockedButton.doClick(0);
			mouse(blockedRow, MouseEvent.MOUSE_PRESSED, 0);
			mouse(blockedRow, MouseEvent.MOUSE_RELEASED, 0);
		});
		settle();
		assertEquals(List.of(IRON_ORE), list.getItemIds());

		// Item just below threshold has no red outline and can be added normally
		JPanel allowedRow = findItemRow("Dragon dagger(p++)");
		assertNull(allowedRow.getBorder());
		assertTrue(find(allowedRow, JButton.class, b -> "+".equals(b.getText())).isEnabled());

		// Pressing Enter for a single valuable item or bulk list blocks only the valuable item
		add("Dragon dagger");
		assertEquals(List.of(IRON_ORE), list.getItemIds());
		assertEquals("Dragon dagger", searchField().getText());
		assertTrue(statusContains("100,000 gp value threshold: Dragon dagger"));

		add("Tin ore, Dragon dagger");
		assertEquals(List.of(IRON_ORE, TIN_ORE), list.getItemIds());
		assertEquals("Dragon dagger", searchField().getText());
		assertTrue(statusContains("Dragon dagger"));

		// Turning off the value threshold updates open search results and allows adding
		when(pluginConfig.valueWarning()).thenReturn(0);
		ConfigChanged event = new ConfigChanged();
		event.setGroup(DropListsConfig.CONFIG_GROUP);
		event.setKey(DropListsConfig.VALUE_WARNING_KEY);
		plugin.onConfigChanged(event);
		settle();

		JPanel unblockedRow = findItemRow("Dragon dagger");
		assertNull(unblockedRow.getBorder());
		assertTrue(find(unblockedRow, JButton.class, b -> "+".equals(b.getText())).isEnabled());
		clickRow("Dragon dagger", "+");
		assertEquals(List.of(IRON_ORE, TIN_ORE, DRAGON_DAGGER), list.getItemIds());

		// Re-enabling threshold still allows removing an already-listed valuable item
		when(pluginConfig.valueWarning()).thenReturn(100_000);
		plugin.onConfigChanged(event);
		settle();
		JPanel listedRow = findItemRow("Dragon dagger");
		assertNotNull(listedRow.getBorder());
		assertTrue(find(listedRow, JButton.class, b -> "×".equals(b.getText())).isEnabled());
		clickRow("Dragon dagger", "×");
		assertEquals(List.of(IRON_ORE, TIN_ORE), list.getItemIds());
	}

	@Test
	public void highAlchemyValueAboveThresholdPreventsAdding() throws Exception
	{
		when(itemManager.getItemComposition(PAYDIRT)).thenAnswer(i ->
		{
			ItemComposition composition = mock(ItemComposition.class);
			when(composition.getId()).thenReturn(PAYDIRT);
			when(composition.getName()).thenReturn("Pay-dirt");
			when(composition.getMembersName()).thenReturn("Pay-dirt");
			when(composition.getHaPrice()).thenReturn(100_000);
			when(composition.getInventoryActions()).thenReturn(new String[]{null, null, null, null, "Drop"});
			return composition;
		});

		DropList list = createList("Mining");
		openEditor("Mining");
		settle();
		search("pay-dirt");
		settle();

		JPanel row = findItemRow("Pay-dirt");
		assertNotNull(row.getBorder());
		assertFalse(find(row, JButton.class, b -> "+".equals(b.getText())).isEnabled());
		assertTrue(row.getToolTipText().contains("Cannot be added"));

		add("Pay-dirt");
		assertTrue(list.getItemIds().isEmpty());
		assertTrue(statusContains("Pay-dirt"));
	}

	@Test
	public void inventoryMenuPreventsAddingItemsAboveValueThreshold() throws Exception
	{
		DropListsPlugin plugin = startPlugin();
		when(itemManager.getItemPrice(DRAGON_DAGGER)).thenReturn(1_250_000L);
		DropList first = createList("First", IRON_ORE);
		DropList second = createList("Second", DRAGON_DAGGER);
		openEditor("First");
		settle();

		// Open-list menu blocks adding valuable item and informs user in chat and panel
		openInventoryMenu(plugin, DRAGON_DAGGER).click("Add to drop list");
		settle();
		assertEquals(List.of(IRON_ORE), first.getItemIds());
		assertTrue(statusContains("Dragon dagger cannot be added"));
		verify(client).addChatMessage(eq(ChatMessageType.GAMEMESSAGE), anyString(),
			eq("Drop Lists: Dragon dagger cannot be added: worth 1,250,000 gp (at or above the 100,000 gp value threshold)."),
			any());

		// Shift submenu also blocks adding valuable item, but allows removing it from a list it's already on
		when(client.isKeyPressed(KeyCode.KC_SHIFT)).thenReturn(true);
		openInventoryMenu(plugin, DRAGON_DAGGER).click("> Add to First");
		openInventoryMenu(plugin, DRAGON_DAGGER).click("> Remove from Second");
		settle();
		assertEquals(List.of(IRON_ORE), first.getItemIds());
		assertEquals(List.of(), second.getItemIds());
	}

	@Test
	public void editorWaitsForTheClientToStart() throws Exception
	{
		DropList list = createList("Mining", IRON_ORE);
		when(client.getGameState()).thenReturn(GameState.STARTING);
		openEditor("Mining");
		settle();
		assertTrue(rows().isEmpty());

		when(client.getGameState()).thenReturn(GameState.LOGIN_SCREEN);
		settle();
		assertEquals(List.of("Iron ore"), rows());
		assertEquals(List.of(IRON_ORE), list.getItemIds());
	}

	private String getItemName(int id)
	{
		return itemNames.computeIfAbsent(id, i -> injector.getInstance(ItemNames.class).search(name -> true).entrySet().stream()
			.filter(e -> e.getValue().contains(i)).map(Map.Entry::getKey).findFirst().orElse("null"));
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

	private void search(String text) throws Exception
	{
		onEdt(() -> searchField().setText(text));
	}

	private void pressEnter() throws Exception
	{
		onEdt(() -> searchField().postActionEvent());
	}

	private void add(String text) throws Exception
	{
		search(text);
		pressEnter();
		settle();
	}

	private void dismissMessage() throws Exception
	{
		onEdt(() -> find(panel, JButton.class, b -> "Dismiss".equals(b.getToolTipText())).doClick(0));
	}

	private JTextField nameField()
	{
		return find(panel, JTextField.class, f -> f != searchField());
	}

	private JTextField searchField()
	{
		return find(panel, JTextField.class, f -> f.getClientProperty("JTextField.placeholderText") != null);
	}

	/** The names of the items shown in the editor. */
	private List<String> rows() throws Exception
	{
		List<String> names = new ArrayList<>();
		onEdt(() -> findRows().forEach(row -> names.add(find(row, JLabel.class, l -> true).getText())));
		return names;
	}

	private void clickRow(String name, String button) throws Exception
	{
		onEdt(() ->
		{
			for (Container row : findRows())
			{
				if (find(row, JLabel.class, l -> true).getText().equals(name))
				{
					find(row, JButton.class, b -> b.getText().equals(button)).doClick(0);
					return;
				}
			}
			throw new AssertionError("No row for " + name);
		});
		settle();
	}

	/** The box that also drops the noted form of an item, or null if its row has none. */
	private JCheckBox notedBox(String name)
	{
		Container row = findRows().stream()
			.filter(r -> find(r, JLabel.class, l -> true).getText().equals(name))
			.findFirst().orElseThrow();
		return find(row, JCheckBox.class, b -> true);
	}

	private List<Container> findRows()
	{
		ItemIcon first = find(panel, ItemIcon.class, i -> true);
		if (first == null)
		{
			return List.of();
		}
		return Arrays.stream(first.getParent().getParent().getComponents())
			.map(c -> (Container) c)
			.filter(row -> find(row, ItemIcon.class, i -> true) != null)
			.collect(Collectors.toList());
	}

	private static void layOut(Container container)
	{
		container.doLayout();
		for (Component child : container.getComponents())
		{
			if (child instanceof Container)
			{
				layOut((Container) child);
			}
		}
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

	private JMenuItem menuItem(String list, String item)
	{
		return Arrays.stream(findButton(text -> text.contains(list)).getComponentPopupMenu().getComponents())
			.map(c -> (JMenuItem) c)
			.filter(i -> i.getText().equals(item))
			.findFirst().orElseThrow();
	}

	private static void mouse(Component component, int id, int y)
	{
		int modifiers = id == MouseEvent.MOUSE_RELEASED ? 0 : InputEvent.BUTTON1_DOWN_MASK;
		int button = id == MouseEvent.MOUSE_DRAGGED ? MouseEvent.NOBUTTON : MouseEvent.BUTTON1;
		component.dispatchEvent(new MouseEvent(component, id, 0, modifiers, 20, 10 + y, 1, false, button));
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

	private DropListsPlugin startPlugin() throws Exception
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
		return plugin;
	}

	private KeyEvent keyEvent(int id, int keyCode)
	{
		return new KeyEvent(panel, id, 0, 0, keyCode, KeyEvent.CHAR_UNDEFINED)
		{
			@Override
			public int getExtendedKeyCode()
			{
				// Only filled in for real key presses
				return keyCode;
			}
		};
	}

	/** Records what the plugin puts in a menu, as Mockito mocks do not remember what they are set to. */
	private static class FakeMenu
	{
		private final Menu menu = mock(Menu.class);
		private final List<String> options = new ArrayList<>();
		private final List<Consumer<MenuEntry>> actions = new ArrayList<>();
		private final List<FakeMenu> submenus = new ArrayList<>();

		FakeMenu(int existingEntries)
		{
			for (int i = 0; i < existingEntries; i++)
			{
				insert(i);
			}
			when(menu.createMenuEntry(anyInt())).thenAnswer(i -> insert(i.getArgument(0)));
		}

		private MenuEntry insert(int idx)
		{
			options.add(idx, "");
			actions.add(idx, null);
			submenus.add(idx, null);
			return mock(MenuEntry.class, i ->
			{
				switch (i.getMethod().getName())
				{
					case "setOption":
						options.set(idx, i.getArgument(0));
						break;
					case "setTarget":
						options.set(idx, (options.get(idx) + " " + i.getArgument(0)).trim());
						break;
					case "onClick":
						actions.set(idx, i.getArgument(0));
						break;
					case "createSubMenu":
						submenus.set(idx, new FakeMenu(0));
						return submenus.get(idx).menu;
				}
				return i.getMock();
			});
		}

		/** The added options from top to bottom, those in a submenu after a ">". */
		List<String> getOptions()
		{
			List<String> all = new ArrayList<>();
			for (int i = options.size() - 1; i >= 0; i--)
			{
				if (!options.get(i).isEmpty())
				{
					all.add(options.get(i).replaceAll("</?col[^>]*>", ""));
				}
				if (submenus.get(i) != null)
				{
					submenus.get(i).getOptions().forEach(option -> all.add("> " + option));
				}
			}
			return all;
		}

		void click(String option)
		{
			for (int i = 0; i < options.size(); i++)
			{
				if (options.get(i).replaceAll("</?col[^>]*>", "").equals(option))
				{
					actions.get(i).accept(null);
					return;
				}
				if (submenus.get(i) != null && option.startsWith("> "))
				{
					submenus.get(i).click(option.substring(2));
					return;
				}
			}
			throw new AssertionError("No option " + option + " in " + getOptions());
		}
	}

	private FakeMenu openInventoryMenu(DropListsPlugin plugin, int itemId)
	{
		Widget widget = mock(Widget.class);
		when(widget.getId()).thenReturn(InterfaceID.Inventory.ITEMS);
		when(widget.getItemId()).thenReturn(itemId);
		MenuEntry examine = mock(MenuEntry.class);
		when(examine.getWidget()).thenReturn(widget);
		when(examine.getOption()).thenReturn("Examine");
		when(examine.getTarget()).thenReturn("");
		when(examine.getIdentifier()).thenReturn(10);

		MenuEntry[] entries = {mock(MenuEntry.class), examine};
		FakeMenu menu = new FakeMenu(entries.length);
		when(client.getMenu()).thenReturn(menu.menu);
		MenuOpened event = new MenuOpened();
		event.setMenuEntries(entries);
		plugin.onMenuOpened(event);
		return menu;
	}

	/** Returns the color an inventory item is outlined with, or null. */
	private Color highlight(int itemId, int quantity)
	{
		clearInvocations(itemManager);
		WidgetItem item = mock(WidgetItem.class);
		when(item.getQuantity()).thenReturn(quantity);
		when(item.getCanvasBounds()).thenReturn(new Rectangle(0, 0, 36, 32));
		Graphics2D graphics = new BufferedImage(36, 32, BufferedImage.TYPE_INT_ARGB).createGraphics();
		injector.getInstance(DropListsOverlay.class).renderItemOverlay(graphics, itemId, item);

		ArgumentCaptor<Color> color = ArgumentCaptor.forClass(Color.class);
		verify(itemManager, atMost(1)).getItemOutline(eq(itemId), eq(quantity), color.capture());
		return color.getAllValues().stream().findFirst().orElse(null);
	}

	@Test
	public void stashWithdrawProtectsItemsUntilDepositOrClueChange()
	{
		DropList list = manager.createList("Gear");
		manager.updateItems(list.getId(), List.of(), List.of(DRAGON_DAGGER, COPPER_ORE));
		ClueProtectionService protection = injector.getInstance(ClueProtectionService.class);

		when(client.getTickCount()).thenReturn(10);
		fireInventoryChanged(protection, COPPER_ORE);
		assertEquals("Drop", leftClickOption(DRAGON_DAGGER));
		assertEquals("Drop", leftClickOption(COPPER_ORE));

		// Container update before chat message on the same tick
		when(client.getTickCount()).thenReturn(11);
		fireInventoryChanged(protection, COPPER_ORE, DRAGON_DAGGER);
		fireChatMessage(protection, "You withdraw your items from the STASH unit.");

		assertEquals("Use", leftClickOption(DRAGON_DAGGER));
		assertNull(highlight(DRAGON_DAGGER, 1));
		assertEquals("Drop", leftClickOption(COPPER_ORE));

		// Equipping and unequipping keeps the item protected
		when(client.getTickCount()).thenReturn(15);
		fireInventoryChanged(protection, COPPER_ORE);
		when(client.getTickCount()).thenReturn(20);
		fireInventoryChanged(protection, COPPER_ORE, DRAGON_DAGGER);
		assertEquals("Use", leftClickOption(DRAGON_DAGGER));

		// Depositing into the STASH unit restores left-click drop
		fireChatMessage(protection, "You deposit your items into the STASH unit.");
		assertEquals("Drop", leftClickOption(DRAGON_DAGGER));
	}

	@Test
	public void stashWithdrawMessageBeforeContainerAndConfigToggle()
	{
		DropList list = manager.createList("Gear");
		manager.updateItems(list.getId(), List.of(), List.of(DRAGON_DAGGER));
		ClueProtectionService protection = injector.getInstance(ClueProtectionService.class);

		when(client.getTickCount()).thenReturn(10);
		fireInventoryChanged(protection, COPPER_ORE);

		// Chat message before container update on the same tick
		when(client.getTickCount()).thenReturn(11);
		fireChatMessage(protection, "You withdraw your items from the STASH unit.");
		fireInventoryChanged(protection, COPPER_ORE, DRAGON_DAGGER);
		assertEquals("Use", leftClickOption(DRAGON_DAGGER));

		// Toggling the setting off immediately restores left-click drop
		when(pluginConfig.protectStashItems()).thenReturn(false);
		assertEquals("Drop", leftClickOption(DRAGON_DAGGER));
		when(pluginConfig.protectStashItems()).thenReturn(true);
		assertEquals("Use", leftClickOption(DRAGON_DAGGER));

		// World hopping keeps protection, logging out clears it
		GameStateChanged hopping = new GameStateChanged();
		hopping.setGameState(GameState.HOPPING);
		protection.onGameStateChanged(hopping);
		assertEquals("Use", leftClickOption(DRAGON_DAGGER));

		GameStateChanged logout = new GameStateChanged();
		logout.setGameState(GameState.LOGIN_SCREEN);
		protection.onGameStateChanged(logout);
		assertEquals("Drop", leftClickOption(DRAGON_DAGGER));
	}

	@Test
	public void readingDifferentClueClearsStashProtection()
	{
		DropList list = manager.createList("Gear");
		manager.updateItems(list.getId(), List.of(), List.of(DRAGON_DAGGER));
		ClueProtectionService protection = injector.getInstance(ClueProtectionService.class);

		when(client.getTickCount()).thenReturn(10);
		fireInventoryChanged(protection, COPPER_ORE);
		when(client.getTickCount()).thenReturn(11);
		fireInventoryChanged(protection, COPPER_ORE, DRAGON_DAGGER);
		fireChatMessage(protection, "You withdraw your items from the STASH unit.");
		assertEquals("Use", leftClickOption(DRAGON_DAGGER));

		// Reading a different clue clears STASH protection
		openClueWidget(protection, "Dig near the tree in Lumbridge.");
		assertEquals("Drop", leftClickOption(DRAGON_DAGGER));
	}

	@Test
	public void stashWithdrawOverridesLeftClickToWearEvenOverOtherSwaps()
	{
		// Works even with no active drop lists (e.g. overriding Menu Entry Swapper's Rub/Drop)
		ClueProtectionService protection = injector.getInstance(ClueProtectionService.class);

		when(client.getTickCount()).thenReturn(10);
		fireInventoryChanged(protection, COPPER_ORE);
		when(client.getTickCount()).thenReturn(11);
		fireInventoryChanged(protection, COPPER_ORE, DRAGON_DAGGER, ItemID.IRON_CHAINBODY);
		fireChatMessage(protection, "You withdraw your items from the STASH unit.");

		assertEquals("Wield", leftClickOption(DRAGON_DAGGER, "Examine", "Drop", "Wield", "Rub"));
		assertEquals("Wear", leftClickOption(ItemID.IRON_CHAINBODY, "Examine", "Drop", "Wear", "Use"));

		// Depositing restores the original left-click option
		fireChatMessage(protection, "You deposit your items into the STASH unit.");
		assertEquals("Rub", leftClickOption(DRAGON_DAGGER, "Examine", "Drop", "Wield", "Rub"));
		assertEquals("Use", leftClickOption(ItemID.IRON_CHAINBODY, "Examine", "Drop", "Wear", "Use"));
	}

	@Test
	public void emoteClueProtectionToggleProtectsRequiredItems()
	{
		DropList list = manager.createList("Gear");
		manager.updateItems(list.getId(), List.of(), List.of(ItemID.IRON_CHAINBODY, COPPER_ORE));
		ClueProtectionService protection = injector.getInstance(ClueProtectionService.class);

		openClueWidget(protection,
			"Dance at the crossroads north of Draynor.<br>Equip an iron chain body, a sapphire ring and a longbow.");

		// Disabled by default
		assertEquals("Drop", leftClickOption(ItemID.IRON_CHAINBODY, "Examine", "Drop", "Wear", "Use"));

		// Enabling emote clue protection overrides left-click to Wear for required items
		when(pluginConfig.protectEmoteClueItems()).thenReturn(true);
		assertEquals("Wear", leftClickOption(ItemID.IRON_CHAINBODY, "Examine", "Drop", "Wear", "Use"));
		assertNull(highlight(ItemID.IRON_CHAINBODY, 1));
		assertEquals("Drop", leftClickOption(COPPER_ORE));

		// Reading a non-emote clue restores left-click Drop
		openClueWidget(protection, "Dig near the tree in Lumbridge.");
		assertEquals("Drop", leftClickOption(ItemID.IRON_CHAINBODY, "Examine", "Drop", "Wear", "Use"));
	}

	private void fireInventoryChanged(ClueProtectionService protection, int... itemIds)
	{
		Item[] items = new Item[itemIds.length];
		for (int i = 0; i < itemIds.length; i++)
		{
			items[i] = new Item(itemIds[i], 1);
		}
		ItemContainer container = mock(ItemContainer.class);
		when(container.getItems()).thenReturn(items);
		protection.onItemContainerChanged(new ItemContainerChanged(InventoryID.INV, container));
	}

	private void fireChatMessage(ClueProtectionService protection, String message)
	{
		ChatMessage event = new ChatMessage(null, ChatMessageType.GAMEMESSAGE, "", message, null, 0);
		protection.onChatMessage(event);
	}

	private void openClueWidget(ClueProtectionService protection, String text)
	{
		Widget widget = mock(Widget.class);
		when(widget.getText()).thenReturn(text);
		when(client.getWidget(InterfaceID.TrailCluetext.TEXT)).thenReturn(widget);

		WidgetLoaded loaded = new WidgetLoaded();
		loaded.setGroupId(InterfaceID.TRAIL_CLUETEXT);
		protection.onWidgetLoaded(loaded);
		clientThread.runFrame();
	}

	/** Hovers an inventory item and returns what left-clicking it would do. */
	private String leftClickOption(int itemId)
	{
		return leftClickOption(itemId, "Examine", "Drop", "Use");
	}

	private String leftClickOption(int itemId, String... options)
	{
		Widget widget = mock(Widget.class);
		when(widget.getId()).thenReturn(InterfaceID.Inventory.ITEMS);
		when(widget.getItemId()).thenReturn(itemId);

		MenuEntry[] entries = new MenuEntry[options.length];
		for (int i = 0; i < options.length; i++)
		{
			entries[i] = mock(MenuEntry.class);
			when(entries[i].getOption()).thenReturn(options[i]);
			MenuAction type = "Use".equals(options[i]) ? MenuAction.WIDGET_TARGET
				: ("Examine".equals(options[i]) || "Drop".equals(options[i])) ? MenuAction.CC_OP_LOW_PRIORITY
				: MenuAction.CC_OP;
			when(entries[i].getType()).thenReturn(type);
			when(entries[i].getWidget()).thenReturn(widget);
		}

		Menu menu = mock(Menu.class);
		when(menu.getMenuEntries()).thenReturn(entries);
		when(client.getMenu()).thenReturn(menu);
		injector.getInstance(MenuEntrySwapService.class).onPostMenuSort(new PostMenuSort());
		return entries[entries.length - 1].getOption();
	}
}

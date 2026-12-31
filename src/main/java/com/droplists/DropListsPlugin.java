package com.droplists;

import com.google.inject.Provides;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import javax.inject.Inject;
import javax.swing.SwingUtilities;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.ItemComposition;
import net.runelite.api.KeyCode;
import net.runelite.api.Menu;
import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.MenuOpened;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetUtil;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.ProfileChanged;
import net.runelite.client.game.ItemManager;
import net.runelite.client.input.KeyManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.JagexColors;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.ColorUtil;
import net.runelite.client.util.HotkeyListener;
import net.runelite.client.util.ImageUtil;
import net.runelite.client.util.QuantityFormatter;
import net.runelite.client.util.Text;

@Slf4j
@PluginDescriptor(
	name = "Drop Lists",
	description = "Manage toggleable item lists that swap inventory left-click to Drop",
	tags = {"inventory", "drop", "menu", "items"}
)
public class DropListsPlugin extends Plugin
{
	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private KeyManager keyManager;

	@Inject
	private ClientToolbar clientToolbar;

	@Inject
	private EventBus eventBus;

	@Inject
	private DropListsConfig config;

	@Inject
	private DropListManager dropListManager;

	@Inject
	private MenuEntrySwapService menuEntrySwapService;

	@Inject
	private ClueProtectionService clueProtectionService;

	@Inject
	private OverlayManager overlayManager;

	@Inject
	private DropListsOverlay overlay;

	@Inject
	private ItemNames itemNames;

	@Inject
	private ItemManager itemManager;

	@Inject
	private ItemLookup itemLookup;

	@Inject
	private ScheduledExecutorService executor;

	private DropListsPanel panel;
	private NavigationButton navButton;

	private final HotkeyListener toggleHotkey = new HotkeyListener(() -> config.toggleHotkey())
	{
		@Override
		public void hotkeyPressed()
		{
			SwingUtilities.invokeLater(() -> toggleAllLists());
		}
	};

	@Override
	protected void startUp()
	{
		eventBus.register(menuEntrySwapService);
		eventBus.register(clueProtectionService);
		clientThread.invoke(clueProtectionService::seedInventory);
		dropListManager.load();

		panel = injector.getInstance(DropListsPanel.class);

		final BufferedImage icon = ImageUtil.loadImageResource(DropListsPlugin.class, "icon.png");
		navButton = NavigationButton.builder()
			.tooltip("Drop Lists")
			.icon(icon)
			.priority(5)
			.panel(panel)
			.build();

		clientToolbar.addNavigation(navButton);
		overlayManager.add(overlay);
		keyManager.registerKeyListener(toggleHotkey);
		executor.execute(itemNames::preload);
		log.debug("Drop Lists started");
	}

	@Override
	protected void shutDown()
	{
		keyManager.unregisterKeyListener(toggleHotkey);
		overlayManager.remove(overlay);
		clientThread.invoke(overlay::clearCache);
		clientToolbar.removeNavigation(navButton);
		navButton = null;
		panel = null;
		dropListManager.shutdown();
		eventBus.unregister(clueProtectionService);
		clientThread.invoke(clueProtectionService::reset);
		eventBus.unregister(menuEntrySwapService);
		log.debug("Drop Lists stopped");
	}

	private void toggleAllLists()
	{
		final boolean paused = !dropListManager.isPaused();
		panel.setPaused(paused);
		// The panel may be closed
		clientThread.invoke(() ->
		{
			if (client.getGameState() == GameState.LOGGED_IN)
			{
				client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", "Drop lists are now " + (paused ? "off." : "on."), null);
			}
		});
	}

	@Provides
	DropListsConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(DropListsConfig.class);
	}

	@Subscribe
	public void onProfileChanged(ProfileChanged event)
	{
		clientThread.invoke(overlay::clearCache);
		// The lists and the panel belong to the Swing EDT
		SwingUtilities.invokeLater(() ->
		{
			dropListManager.load();
			panel.reload();
		});
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		// Resetting the plugin's settings turns the lists back on
		if (event.getGroup().equals(DropListsConfig.CONFIG_GROUP))
		{
			if (event.getKey().equals(DropListsConfig.PAUSED_KEY))
			{
				SwingUtilities.invokeLater(panel::refreshPaused);
			}
			else if (event.getKey().equals(DropListsConfig.VALUE_WARNING_KEY))
			{
				SwingUtilities.invokeLater(panel::refreshEditorRows);
			}
		}
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		// Members items lose their options on free worlds
		if (event.getGameState() == GameState.LOGGED_IN)
		{
			overlay.clearCache();
		}
	}

	@Subscribe
	public void onMenuOpened(MenuOpened event)
	{
		final String openListId = panel.getSelectedListId();
		final boolean showLists = !config.menuNeedsShift() || client.isKeyPressed(KeyCode.KC_SHIFT);
		if (openListId == null && !showLists)
		{
			return;
		}

		MenuEntry[] entries = event.getMenuEntries();
		for (int idx = entries.length - 1; idx >= 0; idx--)
		{
			MenuEntry entry = entries[idx];
			if (entry.getIdentifier() != 10 || !"Examine".equals(entry.getOption()))
			{
				continue;
			}

			Widget widget = entry.getWidget();
			if (widget == null || WidgetUtil.componentToInterface(widget.getId()) != InterfaceID.INVENTORY)
			{
				continue;
			}

			int itemId = entry.getItemId();
			if (itemId <= 0)
			{
				itemId = widget.getItemId();
			}
			if (itemId <= 0)
			{
				continue;
			}

			// Lists hold un-noted ids
			boolean noted = ItemLookup.isNoted(itemManager.getItemComposition(itemId));
			addMenuEntries(idx, itemManager.canonicalize(itemId), noted, entry.getTarget(), openListId, showLists);
			break;
		}
	}

	private void addMenuEntries(int idx, int itemId, boolean noted, String target, String openListId,
		boolean showLists)
	{
		List<DropList> lists = dropListManager.getSnapshot();
		// While a list is being edited, its entry is right in the menu
		if (openListId != null)
		{
			for (DropList list : lists)
			{
				if (list.getId().equals(openListId))
				{
					boolean listed = isListed(list, itemId, noted);
					client.getMenu().createMenuEntry(idx)
						.setOption(listed ? "Remove from drop list" : "Add to drop list")
						.setTarget(target)
						.setType(MenuAction.RUNELITE)
						.onClick(e -> toggleItem(list.getId(), itemId, noted, listed));
					break;
				}
			}
		}

		if (showLists && !lists.isEmpty())
		{
			Menu submenu = client.getMenu().createMenuEntry(idx)
				.setOption("Drop lists")
				.setTarget(target)
				.setType(MenuAction.RUNELITE)
				.createSubMenu();
			for (DropList list : lists)
			{
				boolean listed = isListed(list, itemId, noted);
				// Index 0 is the bottom, so this keeps the lists in order
				submenu.createMenuEntry(0)
					.setOption(listed ? "Remove from" : "Add to")
					.setTarget(ColorUtil.wrapWithColorTag(Text.escapeJagex(list.getName()), JagexColors.MENU_TARGET))
					.setType(MenuAction.RUNELITE)
					.onClick(e -> toggleItem(list.getId(), itemId, noted, listed));
			}
		}
	}

	private static boolean isListed(DropList list, int itemId, boolean noted)
	{
		return noted ? list.getNotedItemIds().contains(itemId) : list.getItemIds().contains(itemId);
	}

	private void toggleItem(String listId, int itemId, boolean noted, boolean listed)
	{
		if (listed)
		{
			if (noted)
			{
				// The un-noted item stays on the list
				SwingUtilities.invokeLater(() -> panel.setNoted(listId, List.of(itemId), false));
			}
			else
			{
				panel.removeItem(listId, itemId);
			}
			return;
		}

		ItemComposition composition = itemManager.getItemComposition(itemId);
		long value = itemLookup.getItemValue(composition);
		if (itemLookup.isValuable(value))
		{
			String name = composition.getMembersName();
			if (name == null || name.equals("null"))
			{
				name = "Item " + itemId;
			}
			String message = name + " cannot be added: worth " + QuantityFormatter.formatNumber(value)
				+ " gp (at or above the " + QuantityFormatter.formatNumber(config.valueWarning()) + " gp value threshold).";
			if (client.getGameState() == GameState.LOGGED_IN)
			{
				client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", "Drop Lists: " + message, null);
			}
			if (listId.equals(panel.getSelectedListId()))
			{
				SwingUtilities.invokeLater(() -> panel.showError(message));
			}
			return;
		}

		if (noted)
		{
			SwingUtilities.invokeLater(() -> panel.setNoted(listId, List.of(itemId), true));
		}
		else
		{
			panel.addItem(listId, itemId);
		}
	}
}

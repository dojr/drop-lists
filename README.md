# Drop Lists

RuneLite plugin for managing toggleable item lists that swap inventory left-click to **Drop**.

> **Priority:** Active drop lists take priority over other plugins (including Menu Entry Swapper) for inventory left-click **Drop**, so you can toggle lists on and off for an activity without changing other plugins. Simply disable the list (or turn all lists off) when you are done with an activity. Hold **Shift** to use Shift-click swaps.

## Usage

1. Open the **Drop Lists** side panel.

   <img width="89" height="62" alt="Drop Lists icon in the RuneLite sidebar" src="https://github.com/user-attachments/assets/930bd4de-416b-4e2a-a7ac-070f9ae5725f" />

2. Create a list, or click one to edit it.

   <img width="225" alt="Drop Lists panel with three lists turned on and one turned off" src="docs/images/lists.png" />

3. Add items by searching for them, or by right-clicking inventory items and choosing **Add to drop list** while the list is open. Only the exact item is matched, so add each potion dose or charge you want to drop.
   - Paste several names separated by commas to add them all at once.
   - Use `*` to add every version of an item, such as `Prayer potion*`.
   - Tick **Noted?** next to an item to drop its noted form too. It is already ticked for items you add by right-clicking a noted one.

   <img width="225" alt="Searching for prayer potion* finds all four doses" src="docs/images/search.png" />

   <img width="316" height="144" alt="Inventory menu with Add to drop list" src="https://github.com/user-attachments/assets/e6a7a905-99e4-4c17-b952-64e0f444b6bc" />
   <img width="383" height="148" alt="Inventory menu with Remove from drop list" src="https://github.com/user-attachments/assets/b14259eb-4553-40a8-8ee0-37b842df1ed9" />

4. Toggle a list on to make left-click Drop for its items and toggle it off to turn off left-click drop.

Items outlined in red are at or above the value threshold and cannot be added; already-listed items above the threshold are also outlined in red. Hover one to see its value.

<img width="225" alt="A list being edited, with Noted toggles and a valuable item outlined in red" src="docs/images/editor.png" />

Right-click a list to delete it, or to copy and share the JSON. Use import to create a list from copied JSON or a comma-separated list of item names. Drag lists to reorder them.

The checkbox next to the **Drop Lists** title turns all lists off, and back on again as they were.

Hold Shift and right-click an inventory item to add it to or remove it from any list without opening the panel.

## Settings

- **Highlight items** outlines the inventory items that a left-click drops (using **Highlight color**).
- **Value warning** blocks adding items worth at least this much (marked red in search with a tooltip explaining why) and marks already-listed items in red, and with **Valuable color** in the inventory, where the whole stack counts. Set to 0 to turn off.
- **Hold Shift for list menu** can be turned off to always show the **Drop lists** menu on inventory items.
- **Toggle all lists** is a hotkey for turning all lists off and back on.
- **Wear STASH items** overrides inventory left-click to **Wear**/**Wield**/**Equip** (and hides the drop outline) for items withdrawn from a STASH unit until you deposit them back or read a different clue step.
- **Wear emote clue items** overrides inventory left-click to **Wear**/**Wield**/**Equip** for items required by the emote clue you last read (useful when pulling clue gear from a bank) until you read a different clue or deposit into a STASH unit.

## Updating the item list

`src/main/resources/com/droplists/item_names.tsv` lets untradeable items be found by name. After a game update adds new items, regenerate it from the latest RuneLite release with `./gradlew updateItemNames` and release a new version. Until then, new untradeable items can still be added by right-clicking them in the inventory.

# Drop Lists

RuneLite plugin for managing toggleable item lists that swap inventory left-click to **Drop**.

## Usage

1. Open the **Drop Lists** side panel.

   <img width="89" height="62" alt="Drop Lists icon in the RuneLite sidebar" src="https://github.com/user-attachments/assets/930bd4de-416b-4e2a-a7ac-070f9ae5725f" />

2. Create a list, or click one to edit it.

   <img width="225" alt="Lists tab with three lists turned on and one turned off" src="docs/images/lists.png" />

3. Add items by searching for them, or by right-clicking inventory items and choosing **Add to drop list** while the list is open. Only the exact item is matched, so add each potion dose or charge you want to drop.
   - Paste several names separated by commas to add them all at once.
   - Use `*` to add every version of an item, such as `Prayer potion*`.

   <img width="225" alt="Searching for prayer potion* finds all four doses" src="docs/images/search.png" />

   <img width="316" height="144" alt="Inventory menu with Add to drop list" src="https://github.com/user-attachments/assets/e6a7a905-99e4-4c17-b952-64e0f444b6bc" />
   <img width="383" height="148" alt="Inventory menu with Remove from drop list" src="https://github.com/user-attachments/assets/b14259eb-4553-40a8-8ee0-37b842df1ed9" />

4. Toggle a list on to make left-click Drop for its items and toggle it off to turn off left-click drop.

Items outlined in red are valuable, or have their left-click overridden by another plugin. Hover one to see why.

<img width="225" alt="A list being edited, with an overridden item and a valuable item outlined in red" src="docs/images/editor.png" />

Right-click a list to delete it, or to copy and share the JSON. Use import to create a list directly from the clipboard. Drag lists to reorder them.

The checkbox next to the **Drop Lists** title turns all lists off, and back on again as they were.

Hold Shift and right-click an inventory item to add it to or remove it from any list without opening the panel.

## Left-clicks tab

Shows what changes the left-click of your inventory items: the drop lists that are on, and each item changed by another plugin. Search at the top to find a list or any changed item, including the items on those lists. RuneLite's Menu Entry Swapper item settings are always listed. Other plugins only change the item under the mouse, so hover an item to check it. Rows in red are on an active drop list, but something else overrides the drop.

<img width="225" alt="Left-clicks tab with active drop lists, Menu Entry Swapper changes and changes by other plugins" src="docs/images/left-clicks.png" />

## Settings

- **Highlight items** outlines the inventory items that a left-click drops.
- **Value warning** marks items worth at least this much: red in the list, and with **Valuable color** in the inventory, where the whole stack counts.
- **Hold Shift for list menu** can be turned off to always show the **Drop lists** menu on inventory items.
- **Toggle all lists** is a hotkey for turning all lists off and back on.

## Updating the item list

`src/main/resources/com/droplists/item_names.tsv` lets untradeable items be found by name. After a game update adds new items, regenerate it from the latest RuneLite release with `./gradlew updateItemNames` and release a new version. Until then, new untradeable items can still be added by right-clicking them in the inventory.

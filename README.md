# Farm Macro

**Lightweight, client-side, step-by-step farming and container automation for Minecraft 1.21.11 (Fabric).**

Build a macro as a list of steps in an in-game editor: walk, turn, click, switch hotbar slots, run commands like `/sell`, and move items in and out of chests. Press a key and it runs, optionally in a loop, with fail-safes that stop it when your tool is nearly broken or your health is low.

Everything runs on your client. Nothing is installed on the server.

| | |
|---|---|
| **Minecraft** | 1.21.11 |
| **Loader** | Fabric Loader (0.17.0 or newer) |
| **Requires** | Fabric API, Java 21 |
| **Side** | Client only |

Other Minecraft versions and other loaders are not supported.

---

## Key Features

- **Visual macro builder**
  - Add steps from an in-game screen: pick a type, type a duration, add it.
  - `Start` / `Stop` and `Loop: ON/OFF` controls, plus a live status line showing the current step and countdown.
  - `Save Config` and `Load Config` for your active macro.
  - Named **presets**: `Save Preset`, `Load Preset`, `Delete Preset`, and `Pick` to cycle through saved names.
  - Per-step `Up`, `Dn`, `Edit`, `Copy` and `Del` buttons on a multi-page step list.
- **Movement and world interaction**
  - `WAIT`, `WALK_FORWARD`, `WALK_BACKWARD`, `STRAFE_LEFT`, `STRAFE_RIGHT`
  - `LOOK_AT` with yaw and pitch (one click on `Capture Look` records where you are facing)
  - `RIGHT_CLICK_WORLD`, `LEFT_CLICK_WORLD`, `HOLD_LEFT_CLICK`, `HOLD_RIGHT_CLICK`
- **Inventory, hotbar and commands**
  - `OPEN_INVENTORY`, `CLOSE_SCREEN`
  - `HOTBAR_SLOT` (select slot 1-9 directly)
  - `RESTOCK_HOTBAR` (refill a hotbar slot from your inventory)
  - `DROP_ITEM` (one item or the whole stack)
  - `PRESS_ENTER`: send a command such as `/sell`, or a chat message
- **Container automation**
  - `CHEST_QUICK_MOVE_ALL`, `TAKE_FROM_CONTAINER`, `PUT_ONE_IN_CONTAINER`, `PUT_ALL_IN_CONTAINER`
  - `Close After` support, plus an optional item filter on `TAKE_FROM_CONTAINER` and `PUT_ALL_IN_CONTAINER`.
  - Storage containers only: chests, barrels, shulker boxes, hoppers, droppers and dispensers. Furnaces, crafting tables and other screens are ignored.
- **Built-in fail-safes**
  - `Min uses`: stops when your held tool has fewer uses left than the value.
  - `Min HP`: stops when your health drops below the value.
  - Also stops on a sudden health drop, a teleport-sized position jump, or a dimension change.
- **Always-safe key handling**
  - Every key the macro presses is released when it stops, changes steps, hits an error, or you disconnect.

---

## How It Works (Under the Hood)

- **Sequential steps.** The engine runs once per client tick and executes your steps one at a time, top to bottom. At the end it either stops or jumps back to step 1, depending on `Loop`.
- **Accurate timing.** Durations are measured with the system clock, not by counting ticks, so a 45-minute `WAIT` stays accurate even when the server lags. Any carried-over timer error is capped, so long loops don't drift.
- **Never skipped.** Every step runs for **at least one full client tick**, so a `0.05 sec` step still gets processed by the game. Decimal durations are fine.
- **Your keybinds, not hardcoded keys.**
  - Movement, attack and use go through your own Forward / Back / Left / Right / Attack / Use key mappings, including mouse buttons.
  - Clicks fire through your bound key, so custom layouts keep working.
  - Hotbar selection is set directly, so non-number hotbar keys don't matter.
  - Held keys are re-applied every tick.
- **Paced container clicks.** After a container opens, the macro waits 5 ticks for the server to send its contents, then clicks at a safe rate:

  | Step | Click rate |
  |---|---|
  | `CHEST_QUICK_MOVE_ALL` | 1 slot every 3 ticks |
  | `TAKE_FROM_CONTAINER` | 1 slot every tick |
  | `PUT_ALL_IN_CONTAINER` | 1 slot every 2 ticks |
  | `PUT_ONE_IN_CONTAINER` | a single click |
  | `RESTOCK_HOTBAR` | 1 click per tick (inventory only, no container open) |

- **Strict slot boundaries for deposits.** In an open container, container slots are `0 .. containerSize - 1`. Your inventory sits at `containerSize` through `containerSize + 35`: the **27 main slots + 9 hotbar slots**. Deposit steps only ever touch that range, and each slot is also checked to belong to your own inventory. **Armor, offhand and crafting slots are never touched.**
- **Container steps wait, then finish.** Their duration is the *maximum time to wait for the container to open*. They end as soon as the work is done, not after the full duration. A duration of `0` waits up to 3 seconds.

---

## How to Use

### Installation

1. Install **Fabric Loader** for Minecraft **1.21.11** and run the game once.
2. Download the **Fabric API** jar for 1.21.11 and put it in `.minecraft/mods/`.
3. Put `farmmacro-<version>.jar` in the same `mods` folder.
4. Launch with the **Fabric** profile.

Check **Options > Controls > Key Binds** for a **Farm Macro** category. If it's there, the mod is loaded.

| Default key | Action |
|---|---|
| `M` | Open the Farm Macro screen |
| `K` | Start / stop the macro without opening the screen |

Both are rebindable. They only work in a world with no other screen open.

### Opening the UI and Building a Macro

1. Join a world and press **`M`**.
2. Use `<` and `Type >` to choose a step type.
3. Type a **duration** and pick `sec` or `min` with the toggle. Decimals work (`0.5`, `0.05`).
4. Fill in the extra controls that appear for that type:
   - `Capture Look` for `LOOK_AT`
   - `Close After: ON/OFF` for container steps
   - a hotbar or inventory slot
   - an item filter
   - command or chat text
5. Click **`Add Step`**. The step appears in the list below.
6. Rearrange with `Up` / `Dn`, duplicate with `Copy`, remove with `Del`.
7. To change a step, click **`Edit`**. It loads into the editor and the button becomes **`Update Step`**. `Cancel` leaves edit mode without changing anything.
8. Set `Loop: ON` if you want it to repeat, then click **`Start`**. The screen closes and a green line shows in the top-left corner:
   `[Macro ON] Step 2/4: WAIT (44:12 remaining)`
9. Press **`K`** at any time to stop it.

Closing the screen auto-saves your active macro to `config/farm_macro.json`.

> The default macro on first launch is: `WALK_FORWARD` 0.5 s, `RIGHT_CLICK_WORLD` 0.5 s, `WAIT` 45 min. Loop starts OFF.

### Example Farm Loops

**1. Auto-sell loop**

| # | Step | Settings |
|---|---|---|
| 1 | `LOOK_AT` | Face your crops, click `Capture Look`, 1.0 sec |
| 2 | *your harvest steps* | `WALK_*`, `LEFT_CLICK_WORLD`, `HOLD_LEFT_CLICK`, etc. for your layout |
| 3 | `PRESS_ENTER` | Text: `/sell`, 1.0 sec |
| 4 | `WAIT` | 60 sec |

Turn `Loop` **ON**. Use your own server's sell command if it differs from `/sell`.

**2. Storage dump loop**

| # | Step | Settings |
|---|---|---|
| 1 | `LOOK_AT` | Face the chest (or hopper / barrel / shulker box), `Capture Look`, 1.0 sec |
| 2 | `RIGHT_CLICK_WORLD` | 0.5 sec (opens the container) |
| 3 | `PUT_ALL_IN_CONTAINER` | Item filter (optional), **`Close After: ON`**, 3.0 sec (max wait for it to open) |
| 4 | `WAIT` | 30 sec |

Turn `Loop` **ON**.

> **Use an item filter.** With the filter blank, `PUT_ALL_IN_CONTAINER` moves *everything* in your 36 inventory slots, including your tools. Enter an id like `wheat` or `minecraft:wheat_seeds` to move only that item.

### Managing Presets and Fail-Safes

**Presets**

- Type a name (up to 32 characters) in the preset box.
- `Save Preset` stores your current steps and loop setting under that name. Saving an existing name updates it.
- `Load Preset` stops the macro if it's running and replaces your active steps with the preset.
- `Pick` cycles through saved names. `Delete Preset` removes one.
- `Load Config` stops the macro and reloads your active config and all presets from disk.
- Presets are saved to `config/farmmacro/`, one file each, immediately when you save or delete.

**Fail-safes**

- The **`Fail-Safes: ON/OFF`** button is the master toggle. Default: ON.
- **`Min uses`** (default `15`): stops when the tool in your main hand has fewer uses left than this. Items that can't be damaged are ignored. `0` disables this check.
- **`Min HP`** (default `6`): stops when your health falls below this. Health is in half-hearts, so `6` is 3 hearts and `20` is full health. `0` disables this check.
- Also active while fail-safes are ON:
  - a health drop of 6 or more in one tick
  - moving more than 5 blocks in one tick (teleport)
  - a dimension or world change
- You can change the health-drop and teleport thresholds in `config/farm_macro.json` under `failSafe` (`maxHealthDropPerTick`, `maxMovePerTick`).
- A fail-safe stop releases all keys and posts one chat message, for example `[Farm Macro] FAIL-SAFE: stopped - health low (4.0)`.
- Regardless of the toggle, the macro also stops if you die, leave the world, or disconnect.

---

## Step Reference

Every step has a **duration**. For steps that act once (clicks, screen and hotbar steps), the macro does the action, then waits out the rest of the duration.

| Step | Parameters | What it does |
|---|---|---|
| `WAIT` | duration | Releases all keys and idles. Durations up to 7 days are accepted. |
| `WALK_FORWARD` | duration | Holds your Forward key. |
| `WALK_BACKWARD` | duration | Holds your Back key. |
| `STRAFE_LEFT` | duration | Holds your Left key. |
| `STRAFE_RIGHT` | duration | Holds your Right key. |
| `LOOK_AT` | duration, yaw, pitch (`Capture Look`) | Smoothly turns your camera to the captured yaw and pitch over the duration, taking the shortest way round. Pitch is limited to -90 to 90. |
| `RIGHT_CLICK_WORLD` | duration | One use-click on whatever you are aiming at, then waits. |
| `LEFT_CLICK_WORLD` | duration | One attack-click, then waits. |
| `HOLD_LEFT_CLICK` | duration | Holds your Attack key for the duration. |
| `HOLD_RIGHT_CLICK` | duration | Holds your Use key for the duration. |
| `OPEN_INVENTORY` | duration | Opens your inventory if no screen is open. Closes an open inventory or container. |
| `CLOSE_SCREEN` | duration | Closes whatever screen is open. |
| `HOTBAR_SLOT` | slot 1-9 | Selects that hotbar slot directly. |
| `RESTOCK_HOTBAR` | slot (`Current` or 1-9), item filter (blank = automatic), duration | Tops up the hotbar slot from your main inventory. Blank filter uses the item already in that slot, or the last item seen there. Waits if a container is open. |
| `DROP_ITEM` | slot (`Current` or 1-9), `Drop: 1 Item` / `Drop: Full Stack` | Drops from the chosen hotbar slot. |
| `PRESS_ENTER` | text (up to 256 characters) | Text starting with `/` runs as a command. Any other text is sent as chat. Blank text presses Enter on the open screen (experimental). |
| `CHEST_QUICK_MOVE_ALL` | `Close After`, duration (max wait) | Shift-clicks every container slot into your inventory, 1 slot per 3 ticks. |
| `TAKE_FROM_CONTAINER` | item filter (blank = everything), `Close After`, duration (max wait) | Shift-clicks matching items from the container into your inventory, 1 slot per tick. |
| `PUT_ONE_IN_CONTAINER` | `Hotbar` or `Inventory` + slot number (hotbar 1-9, inventory 1-27), `Close After`, duration (max wait) | Shift-clicks the whole stack in that one slot into the open container. |
| `PUT_ALL_IN_CONTAINER` | item filter (blank = everything), `Close After`, duration (max wait) | Shift-clicks your 27 main + 9 hotbar slots into the open container, 1 slot per 2 ticks. |

Item filters accept `wheat` or `minecraft:wheat`; invalid ids are rejected with a message.

---

## Safety and Server Compatibility

- **Client-side automation tool.** Farm Macro sends the same kinds of packets a player does: key input, slot clicks, hotbar selection, drops, chat and commands. It adds no custom packets and needs nothing installed on the server.
- **Check server rules first.** Many multiplayer servers ban or restrict AFK macros, auto-farming, automated clicking or inventory automation, and anti-cheat may flag them. You are responsible for following the rules of any server you use it on.
- **Know the limits.**
  - Steps run one at a time, so you can't walk and click at the same moment.
  - There is no pathfinding or block detection. The macro does exactly what you program.
  - Container steps need the container to be in reach and opened by an earlier `RIGHT_CLICK_WORLD` step.
  - Only chests, barrels, shulker boxes, hoppers, droppers and dispensers are supported.
- **Don't leave it unattended somewhere dangerous.** Fail-safes reduce risk but cannot prevent every loss.
- **Stop any time.** Press `K`, or open the screen with `M` and click `Stop`.

**Config files:** `config/farm_macro.json` (active macro and fail-safe settings) and `config/farmmacro/*.json` (presets).

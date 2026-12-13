# Farm Macro

**Lightweight, client-side, step-by-step farming and container automation for Minecraft 1.21.11 (Fabric).**

Build a macro as a list of steps in an in-game editor: walk, turn, jump, sneak, click, switch hotbar slots, run commands like `/sell`, and move items in and out of chests. Press a key and it runs, optionally in a loop, with fail-safes that stop it when your tool is nearly broken or your health is low. Optional auto-eat and low-health logout are built in.

Everything runs on your client. Nothing is installed on the server.

| | |
|---|---|
| **Version** | 2.3.0 |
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
  - A row of **per-step options** under the editor (`Jitter`, `With Prev`, `Sprint`, `Fast`, `Wait (s)`, `Yaw` / `Pitch`, depending on the step type).
  - A `Settings` button that shows an extra row for **low-health logout** and **auto-eat**.
- **Movement and world interaction**
  - `WAIT`, `WALK_FORWARD` (optional sprint), `WALK_BACKWARD`, `STRAFE_LEFT`, `STRAFE_RIGHT`
  - `HOLD_JUMP` (hold the jump key) and `JUMP_ONCE` (one jump)
  - `SNEAK` (hold Shift for the duration)
  - `LOOK_AT` with typed yaw and pitch (or one click on `Capture Look` to record where you are facing)
  - `RIGHT_CLICK_WORLD`, `LEFT_CLICK_WORLD`, `HOLD_LEFT_CLICK`, `HOLD_RIGHT_CLICK`
  - **`With Prev`**: walk, strafe, jump, sneak and hold-click steps can run at the same time.
- **Inventory, hotbar and commands**
  - `OPEN_INVENTORY`, `CLOSE_SCREEN`
  - `HOTBAR_SLOT` (select slot 1-9 directly)
  - `RESTOCK_HOTBAR` (refill a hotbar slot from your inventory)
  - `DROP_ITEM` (one item or the whole stack)
  - `PRESS_ENTER`: send a command such as `/sell`, or a chat message
- **Container automation**
  - `CHEST_QUICK_MOVE_ALL`, `TAKE_FROM_CONTAINER`, `PUT_ONE_IN_CONTAINER`, `PUT_ALL_IN_CONTAINER`
  - `FILL_CONTAINER_UNTIL_FULL`: keeps moving matching items in until the container is full or its wait time is over.
  - `CLICK_MENU_SLOT`: left or right click one slot of a chest-style menu.
  - `Close After` support, an optional item filter on `TAKE_FROM_CONTAINER`, `PUT_ALL_IN_CONTAINER` and `FILL_CONTAINER_UNTIL_FULL`, and a per-step `Fast` toggle for faster transfers.
  - Storage containers only: chests, barrels, shulker boxes, hoppers, droppers and dispensers. Furnaces, crafting tables and other screens are ignored.
- **Menu-safe auto-eat**
  - Eats from a hotbar slot you choose when hunger drops to your threshold, keeps eating until you are full, then puts everything back and carries on.
- **Per-step timing randomization**
  - Optional random extra delay of at most 150 ms on any step.
- **Built-in fail-safes**
  - `Min uses`: stops when a tool you are using has this many uses left or fewer. By default this is only checked right before a step attacks, mines or uses an item; turn on `Held Guard` to also stop whenever you merely hold a low tool.
  - `Min HP`: stops when your health drops below the value.
  - Also stops on a sudden health drop, a teleport-sized position jump, or a dimension change.
  - Optional **low-health logout**: disconnects from the server when your health falls to a heart threshold you set.
- **Always-safe key handling**
  - Every key the macro presses (movement, jump, sneak, sprint, attack, use) is released when it stops, changes steps, hits an error, a fail-safe fires, auto-eat takes over, or you disconnect.

---

## What's New in v2.3.0

- **`SNEAK` step.** Holds Shift for the step's duration. It works with `With Prev`, `Jitter` and the other timing options, the same as the other movement steps.
- **Tool protection is now an active-use gate.** A low tool stops the macro only right before a step that attacks, mines or uses an item, and is checked again every tick while that step runs, instead of stopping the macro for merely holding a low tool during any step.
- **`Held Guard` toggle** (new `Tool` tab in `Settings`). When ON, holding a tool at or below `Min uses` stops the macro even during idle or non-tool steps, matching the old v2.2.0 behavior. Default OFF.
- **`Min uses` now stops at or below the value**, not only strictly below it.
- **Auto-eat closes open screens before eating**, instead of only waiting for them to close on their own. It retries up to 5 times, then waits 30 seconds before trying again.
- **Auto-eat waits for the macro's own container steps.** If a container step (take, put, fill, menu click) is due soon, or the current step may be opening a container (right-click, hold use, a command), eating waits for that step to finish first, for at most 20 seconds, instead of closing a container the macro just opened.
- **Upgrading:** `v2.2.0` configs and presets load unchanged. `stopOnLowHeldTool` defaults to OFF, so a held low tool no longer stops the macro on its own until you turn `Held Guard` on.

---

## What's New in v2.2.0

- **`With Prev`**: walk, strafe, `HOLD_JUMP`, `JUMP_ONCE` and hold-click steps can run together. Optional `Sprint` on `WALK_FORWARD`.
- **New steps:** `HOLD_JUMP`, `JUMP_ONCE`, `FILL_CONTAINER_UNTIL_FULL`, `CLICK_MENU_SLOT`.
- **`Fast` toggle** for container transfers (several slot clicks per tick). Paced stays the default.
- **Fill Until Full** with an active `Wait (s)` scan that also catches newly arriving items.
- **Typed `Yaw` / `Pitch`** for `LOOK_AT`, next to `Capture Look`.
- **Auto-eat**: hunger threshold, food slot 1-9, eats until `20/20`, yields to any open screen.
- **`Jitter`**: optional random extra delay of up to 150 ms per step.
- **`CLICK_MENU_SLOT`** with natural pacing (a short settle before the click and a brief hold after it).
- **Low-health logout** fail-safe.
- **Upgrading:** `v2.1.0` configs and presets load unchanged. Every new option starts OFF (auto-eat, logout, `With Prev`, `Sprint`, `Fast`, `Jitter`).

---

## How It Works (Under the Hood)

- **Steps run top to bottom.** The engine runs once per client tick and executes your steps one after another. At the end it either stops or jumps back to step 1, depending on `Loop`. The only exception is a `With Prev` group (see below), which runs several movement and click steps together as one unit.
- **Accurate timing.** Durations are measured with the system clock, not by counting ticks, so a 45-minute `WAIT` stays accurate even when the server lags. Any carried-over timer error is capped, so long loops don't drift.
- **Never skipped.** Every step runs for **at least one full client tick**, so a `0.05 sec` step still gets processed by the game. Decimal durations are fine.
- **Your keybinds, not hardcoded keys.**
  - Movement, jump, sneak, sprint, attack and use go through your own key mappings, including mouse buttons.
  - Clicks fire through your bound key, so custom layouts keep working.
  - Hotbar selection is set directly, so non-number hotbar keys don't matter.
  - Held keys are re-applied every tick.
  - If you use "Toggle Sprint" or "Toggle Sneak" in the game's controls, the macro handles them correctly and turns the key back off when it is done.
- **`With Prev` groups.**
  - Turn on `With Prev` for a walk, strafe, `HOLD_JUMP`, `JUMP_ONCE`, `SNEAK` or hold-click step and it starts together with the step before it. Several `With Prev` steps in a row join the same group.
  - Each step in the group keeps its own duration and releases its own key when that duration ends. The group is finished when every step in it is finished, and then the macro moves on.
  - The status line shows the first step of the group and the time left until the whole group is done.
  - If the step before is not a walk, strafe, jump, sneak or hold-click step, `With Prev` has nothing to join. The step then runs normally after it, and the editor tells you so.
  - Only walk, strafe, jump, sneak and hold-click steps can be grouped. `PRESS_ENTER`, inventory, hotbar, drop, restock, look and container steps always run on their own.
  - **Tip:** put a short `WAIT` between one `With Prev` group and the next, so the keys and clicks reset cleanly before the next group starts.
- **Paced container clicks.** After a container opens, the macro waits 5 ticks for the server to send its contents, then clicks at a safe rate. With `Fast` ON on a step, it waits 2 ticks and does up to 4 clicks per tick instead.

  | Step | Paced (default) | `Fast` ON |
  |---|---|---|
  | `CHEST_QUICK_MOVE_ALL` | 1 slot every 3 ticks | up to 4 slots per tick |
  | `TAKE_FROM_CONTAINER` | 1 slot every tick | up to 4 slots per tick |
  | `PUT_ALL_IN_CONTAINER` | 1 slot every 2 ticks | up to 4 slots per tick |
  | `FILL_CONTAINER_UNTIL_FULL` | 1 slot every 2 ticks | up to 4 slots per tick |
  | `PUT_ONE_IN_CONTAINER` | a single click | no `Fast` option |
  | `CLICK_MENU_SLOT` | a single click, with hover and hold pacing | no `Fast` option |
  | `RESTOCK_HOTBAR` | 1 click per tick (inventory only, no container open) | no `Fast` option |

- **Strict slot boundaries.** In an open container, container slots are `0 .. containerSize - 1`. Your inventory sits at `containerSize` through `containerSize + 35`: the **27 main slots + 9 hotbar slots**. Deposit and fill steps only ever touch that inventory range, and each slot is also checked to belong to your own inventory. `CLICK_MENU_SLOT` only ever clicks container slots `0 .. containerSize - 1`. **Armor, offhand and crafting slots are never touched.** `Fast` does not change any of these limits.
- **Container steps wait, then finish.** For `CHEST_QUICK_MOVE_ALL`, `TAKE_FROM_CONTAINER`, `PUT_ONE_IN_CONTAINER`, `PUT_ALL_IN_CONTAINER`, `FILL_CONTAINER_UNTIL_FULL` and `CLICK_MENU_SLOT`, the duration is the *maximum time to wait for the container to open*. They end as soon as the work is done, not after the full duration. A duration of `0` waits up to 3 seconds. `FILL_CONTAINER_UNTIL_FULL` can keep running after the container opens, for as long as its `Wait (s)` allows.
- **Randomized timing (optional).** With `Jitter` on, a step gets a random extra delay between 0 and the chosen value (50, 100 or 150 ms, never more than 150 ms). It only adds time and never shortens a step, and every step still runs at least one tick.
- **Tool gate.** Right before a step that attacks, mines or uses an item starts (and again every tick while it runs), the macro checks the held item. If its remaining uses are at or below `Min uses`, the macro stops before that action fires.
- **Auto-eat and containers.** Eating never force-closes a container that a later step needs. If a container step is due soon, or the current step may be opening one, eating waits for it to finish, for at most 20 seconds, before closing anything and starting to eat.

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
   - `Capture Look` for `LOOK_AT`, or type exact `Yaw` and `Pitch` in the row below
   - `Close After: ON/OFF` for container steps
   - `Left Click` / `Right Click` and a slot number for `CLICK_MENU_SLOT`
   - a hotbar or inventory slot
   - an item filter
   - command or chat text
5. Check the **options row** under the editor. It always has `Jitter`, and shows `With Prev`, `Sprint`, `Fast`, `Wait (s)` or `Yaw` / `Pitch` when the step type supports them.
6. Click **`Add Step`**. The step appears in the list below.
7. Rearrange with `Up` / `Dn`, duplicate with `Copy`, remove with `Del`.
8. To change a step, click **`Edit`**. It loads into the editor and the button becomes **`Update Step`**. `Cancel` leaves edit mode without changing anything.
9. Set `Loop: ON` if you want it to repeat, then click **`Start`**. The screen closes and a green line shows in the top-left corner:
   `[Macro ON] Step 2/4: WAIT (44:12 remaining)`
10. Press **`K`** at any time to stop it.

Closing the screen auto-saves your active macro to `config/farm_macro.json`.

> The default macro on first launch is: `WALK_FORWARD` 0.5 s, `RIGHT_CLICK_WORLD` 0.5 s, `WAIT` 45 min. Loop starts OFF.

> The `Settings` row is hidden by default. On small windows at a high GUI scale, leave it hidden or lower the GUI scale to see more of the step list.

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

**3. Sprint-and-harvest sweep (`With Prev`)**

| # | Step | Settings |
|---|---|---|
| 1 | `LOOK_AT` | Face along your field, 1.0 sec |
| 2 | `WALK_FORWARD` | `Sprint: ON`, 30 sec |
| 3 | `HOLD_LEFT_CLICK` | `With Prev: ON`, 30 sec (runs together with step 2) |
| 4 | `WAIT` | 1 sec (lets keys and clicks reset before the next group) |

Turn `Loop` **ON**.

**4. Fill a chest until it is full**

| # | Step | Settings |
|---|---|---|
| 1 | `LOOK_AT` | Face the chest, `Capture Look`, 1.0 sec |
| 2 | `RIGHT_CLICK_WORLD` | 0.5 sec (opens the container) |
| 3 | `FILL_CONTAINER_UNTIL_FULL` | Item filter (optional), **`Close After: ON`**, `Wait (s)`: 120, 3.0 sec (max wait for it to open) |
| 4 | `WAIT` | 30 sec |

This keeps moving matching items into the chest for up to 120 seconds, including items that arrive while it is open. It leaves as soon as the chest is full or the 120 seconds are over.

### Managing Presets, Fail-Safes, Auto-Eat and Tool Guard

**Presets**

- Type a name (up to 32 characters) in the preset box.
- `Save Preset` stores your current steps and loop setting under that name. Saving an existing name updates it.
- `Load Preset` stops the macro if it's running and replaces your active steps with the preset.
- `Pick` cycles through saved names. `Delete Preset` removes one.
- `Load Config` stops the macro and reloads your active config and all presets from disk.
- Presets are saved to `config/farmmacro/`, one file each, immediately when you save or delete. All per-step options (`With Prev`, `Sprint`, `Fast`, `Jitter`, slot, `Wait (s)`, yaw, pitch) are saved with each step.
- Fail-safe and auto-eat settings belong to your active config, not to presets.

**Fail-safes**

- The **`Fail-Safes: ON/OFF`** button is the master toggle. Default: ON.
- **`Min uses`** (default `15`): stops when a tool you are using has this many uses left or fewer. Items that can't be damaged are ignored. `0` disables this check. By default it only runs during steps that attack, mine or use items; turn on `Held Guard` below to also stop when you are merely holding a low tool.
- **`Min HP`** (default `6`): stops when your health falls below this. Health is in half-hearts, so `6` is 3 hearts and `20` is full health. `0` disables this check.
- Also active while fail-safes are ON:
  - a health drop of 6 or more in one tick
  - moving more than 5 blocks in one tick (teleport)
  - a dimension or world change
- You can change the health-drop and teleport thresholds in `config/farm_macro.json` under `failSafe` (`maxHealthDropPerTick`, `maxMovePerTick`).
- A fail-safe stop releases all keys and posts one chat message, for example `[Farm Macro] FAIL-SAFE: stopped - health low (4.0)`.
- Regardless of the toggle, the macro also stops if you die, leave the world, or disconnect.

**Held Guard**

Click **`Settings`** in the top bar, then use the tab button to pick `Tool`.

- **`Held Guard: ON/OFF`** (default OFF). When ON, holding a tool at or below `Min uses` stops the macro even during idle or non-tool steps, as in v2.2.0 and earlier.
- When OFF, a low tool stops the macro only right before a step that attacks, mines or uses an item.

**Low-health logout**

Click **`Settings`** in the top bar, then use the tab button to pick `Logout`.

- **`Low-HP Logout: ON/OFF`** (default OFF) and **`Hearts`** (default `2`). One heart is 2 health points, so `2` hearts is 4 HP and `10` hearts is full health. Decimals such as `2.5` are accepted.
- When your health falls to or below the threshold, the macro releases all keys, closes any open container, stops, posts a chat message and disconnects from the server.
- It has its own switch and does not depend on the `Fail-Safes` master toggle.
- It is **not** triggered by:
  - a teleport-sized jump (more than 5 blocks in one tick) or a dimension or world change, and for 10 seconds afterwards
  - low health that was not caused by recent damage: your health must have actually dropped within the last 10 seconds
  - a strong Slowness effect (Slowness VII or higher), which is how many freeze tools hold a player in place
- The client cannot know for certain that a staff member froze you. These rules only reduce the risk of logging out while frozen.
- It starts watching when you start the macro and keeps watching after a fail-safe stops the macro. For example, if `Min HP` stops the macro first, a lower logout threshold can still fire. A manual `Stop` or `K`, `Finished`, loading a preset or config, dying, or leaving the world turns it off until the next start.
- In singleplayer it only stops the macro and does not disconnect.

**Auto-Eat**

Click **`Settings`** in the top bar, then use the tab button to pick `Auto-Eat`.

- **`Auto-Eat: ON/OFF`** (default OFF), **`Slot: 1-9`** (the hotbar slot that holds your food, default 9) and **`Eat at`** (hunger threshold in hunger points, `1`-`19`, default `14`; 20 is full, so `14` is 7 shanks).
- Auto-eat works while the macro is running. It watches your hunger, and when it is at or below the threshold it:
  1. releases all held keys,
  2. closes any open screen or container, waiting a few ticks so the server registers the close,
  3. switches to the food slot,
  4. starts eating the food directly, so a chest or other block under your crosshair is never opened,
  5. keeps eating bite after bite until your hunger reaches `20/20`,
  6. then puts your original hotbar slot back, shifts the step timers by the time spent eating, and carries on with the same step. The countdown is paused while it eats.
- **Closes blocking screens:** rather than only waiting for an open screen to close, it now closes it (both the container and the client screen) so it isn't delayed. It retries up to 5 times if a screen keeps reopening, then waits 30 seconds before trying again.
- **Container-safe:** it will not close a container that the macro's own next step needs. If a container step (take, put, fill, menu click) is due soon, or the current step may be opening a container (right-click, hold use, a command), eating waits for that step to finish first, for at most 20 seconds, so it never closes a chest the macro just opened.
- **If a screen opens mid-meal** for some other reason, it closes that screen too, pauses briefly, and continues eating once it is gone and you are still hungry.
- **Safe moments only:** it starts during walk, strafe, jump, sneak, hold-click, `WAIT`, `LOOK_AT`, `PRESS_ENTER`, single click and `HOTBAR_SLOT` steps, after the step has run at least one tick. It never starts in the middle of a drop, restock, inventory or container step.
- **Food only:** the food slot must hold an edible item. An empty slot or a non-food item (for example blocks) is never used.
- **Limits:** it gives up if nothing happens for 8 seconds (no bite started, no food eaten, hunger unchanged), and a single meal is capped at 120 seconds. If it stops before you are full (for example, no food left), it posts one message such as `Auto-eat stopped at 14/20` and waits 30 seconds before trying again.

---

## Step Reference

Every step has a **duration**. For steps that act once (clicks, jumps, screen and hotbar steps), the macro does the action, then waits out the rest of the duration.

| Step | Parameters | What it does |
|---|---|---|
| `WAIT` | duration | Releases all keys and idles. Durations up to 7 days are accepted. |
| `WALK_FORWARD` | duration, optional `Sprint`, optional `With Prev` | Holds your Forward key, and your Sprint key too if `Sprint` is ON. Normal Minecraft sprint rules apply (for example, you can't sprint when hungry). |
| `WALK_BACKWARD` | duration, optional `With Prev` | Holds your Back key. |
| `STRAFE_LEFT` | duration, optional `With Prev` | Holds your Left key. |
| `STRAFE_RIGHT` | duration, optional `With Prev` | Holds your Right key. |
| `HOLD_JUMP` | duration, optional `With Prev` | Holds your Jump key for the duration, so you keep jumping while on the ground. |
| `JUMP_ONCE` | duration, optional `With Prev` | Presses your Jump key once at the start of the step (one jump), then waits out the duration. |
| `SNEAK` (shown as `Sneak (Shift)`) | duration, optional `With Prev` | Holds your Shift (sneak) key for the duration, then releases it. |
| `LOOK_AT` | duration, yaw, pitch (type them, or `Capture Look`) | Smoothly turns your camera to the yaw and pitch over the duration, taking the shortest way round. Yaw is wrapped to -180 to 180, pitch is limited to -90 to 90. Empty or invalid numbers show a red message and the step is not added. |
| `RIGHT_CLICK_WORLD` | duration | One use-click on whatever you are aiming at, then waits. |
| `LEFT_CLICK_WORLD` | duration | One attack-click, then waits. |
| `HOLD_LEFT_CLICK` | duration, optional `With Prev` | Holds your Attack key for the duration. |
| `HOLD_RIGHT_CLICK` | duration, optional `With Prev` | Holds your Use key for the duration. |
| `OPEN_INVENTORY` | duration | Opens your inventory if no screen is open. Closes an open inventory or container. |
| `CLOSE_SCREEN` | duration | Closes whatever screen is open. |
| `HOTBAR_SLOT` | slot 1-9 | Selects that hotbar slot directly. |
| `RESTOCK_HOTBAR` | slot (`Current` or 1-9), item filter (blank = automatic), duration | Tops up the hotbar slot from your main inventory. Blank filter uses the item already in that slot, or the last item seen there. Waits if a container is open. |
| `DROP_ITEM` | slot (`Current` or 1-9), `Drop: 1 Item` / `Drop: Full Stack` | Drops from the chosen hotbar slot. |
| `PRESS_ENTER` | text (up to 256 characters) | Text starting with `/` runs as a command. Any other text is sent as chat. Blank text presses Enter on the open screen (experimental). |
| `CHEST_QUICK_MOVE_ALL` | `Close After`, optional `Fast`, duration (max wait) | Shift-clicks every container slot into your inventory, 1 slot per 3 ticks (`Fast`: up to 4 per tick). |
| `TAKE_FROM_CONTAINER` | item filter (blank = everything), `Close After`, optional `Fast`, duration (max wait) | Shift-clicks matching items from the container into your inventory, 1 slot per tick (`Fast`: up to 4 per tick). |
| `PUT_ONE_IN_CONTAINER` | `Hotbar` or `Inventory` + slot number (hotbar 1-9, inventory 1-27), `Close After`, duration (max wait) | Shift-clicks the whole stack in that one slot into the open container. |
| `PUT_ALL_IN_CONTAINER` | item filter (blank = everything), `Close After`, optional `Fast`, duration (max wait) | Shift-clicks your 27 main + 9 hotbar slots into the open container, 1 slot per 2 ticks (`Fast`: up to 4 per tick). |
| `FILL_CONTAINER_UNTIL_FULL` (shown as `Fill Until Full`) | item filter (blank = everything), `Close After`, optional `Fast`, `Wait (s)` (default 30), duration (max wait to open) | Moves matching items from your 36 inventory slots into the open container, and keeps scanning for the whole `Wait (s)` window, so items that arrive while it is open (pickups, drops, hoppers, water streams) are moved too. It ends immediately when **either** the container cannot take any more of the matching items **or** `Wait (s)` runs out, and then applies `Close After`. `Wait (s)` counts from the moment the container is ready. `Wait = 0` does a single pass and does not wait for new items. It also ends if the container is closed. Items the container rejects (for example a shulker box into a shulker box) are skipped, and clicks are capped so it can never spam. While waiting, the status line counts down the `Wait (s)` time. |
| `CLICK_MENU_SLOT` (shown as `Click Menu Slot`) | `Left Click` / `Right Click`, slot `0`-`53` (`0` = top-left, counted row by row), `Close After`, duration (max wait) | Clicks one slot of an open chest-style container or server menu (never the pause menu). It waits for the container to open and sync, then for the slot to hold an item (up to the duration, otherwise nothing is clicked). It settles on the slot for 0.10 to 0.20 s (2-4 ticks), clicks, holds for 0.10 to 0.15 s (2-3 ticks), then releases: `Close After` closes the menu, or the step ends. Only container slots `0 .. containerSize - 1` can be clicked; an out-of-range slot number does nothing. It sends a normal pick-up click, like clicking with the mouse. If the server closes the menu by itself after your click, the step ends right away. Slot clicks are single packets, so the settle and hold are timing only, with no cursor movement. |

Item filters accept `wheat` or `minecraft:wheat`; invalid ids are rejected with a message.

### Per-step options

These appear in the options row under the editor, and are saved with each step.

| Option | Applies to | What it does |
|---|---|---|
| `With Prev` | walk, strafe, `HOLD_JUMP`, `JUMP_ONCE`, `SNEAK`, hold-click steps | Starts the step together with the previous step instead of after it. Default OFF. |
| `Sprint` | `WALK_FORWARD` | Also holds your Sprint key. Default OFF. |
| `Fast` | `CHEST_QUICK_MOVE_ALL`, `TAKE_FROM_CONTAINER`, `PUT_ALL_IN_CONTAINER`, `FILL_CONTAINER_UNTIL_FULL` | Up to 4 slot clicks per tick and a 2-tick open wait, instead of the paced default. Default OFF. |
| `Wait (s)` | `FILL_CONTAINER_UNTIL_FULL` | How long to keep scanning and moving items. Default 30. `0` = single pass. |
| `Yaw` / `Pitch` | `LOOK_AT` | Exact angles. `Capture Look` fills them in from where you are facing. |
| `Jitter` | every step | Cycles `OFF`, `0-50ms`, `0-100ms`, `0-150ms`. Adds a random extra delay up to that value, never more than 150 ms, and never shortens a step. On steps that end when their work is done (container steps, `RESTOCK_HOTBAR`, `CLICK_MENU_SLOT`), it is a short pause after the work finishes. Default OFF. |

---

## Safety and Server Compatibility

- **Client-side automation tool.** Farm Macro sends the same kinds of packets a player does: key input, slot clicks, hotbar selection, item use, drops, chat and commands. It adds no custom packets and needs nothing installed on the server.
- **Check server rules first.** Many multiplayer servers ban or restrict AFK macros, auto-farming, automated clicking or inventory automation, and anti-cheat may flag them. You are responsible for following the rules of any server you use it on.
- **Know the limits.**
  - Steps run one at a time, except walk, strafe, jump, sneak and hold-click steps that you group with `With Prev`. Everything else (commands, inventory, hotbar, drop, restock, look and container steps) never runs together with another step.
  - There is no pathfinding or block detection. The macro does exactly what you program.
  - Container steps need the container to be in reach and opened by an earlier `RIGHT_CLICK_WORLD` step.
  - Only chests, barrels, shulker boxes, hoppers, droppers and dispensers are supported.
  - `Fast` sends several slot clicks per tick. If a server is strict or items desync, turn `Fast` OFF and use the paced default.
  - Auto-eat only works while the macro is running, and the low-health logout cannot detect staff freezes with certainty.
  - `Held Guard` OFF means a low tool only stops the macro right before it would be used; ON means holding it stops the macro at any time, as in earlier versions.
- **Don't leave it unattended somewhere dangerous.** Fail-safes reduce risk but cannot prevent every loss.
- **Stop any time.** Press `K`, or open the screen with `M` and click `Stop`.

**Config files:** `config/farm_macro.json` (active macro, fail-safe settings including the low-health logout and the held-tool guard, and auto-eat settings) and `config/farmmacro/*.json` (presets). In `farm_macro.json`, the logout settings are `lowHealthDisconnect` and `disconnectHearts` under `failSafe`, `stopOnLowHeldTool` (the `Held Guard` toggle) is also under `failSafe`, and the auto-eat settings are `enabled`, `foodSlot` and `hungerThreshold` under `autoEat`.

*[日本語 README](README.ja.md)*

# Class Loadout (classloadout)

A standalone Minecraft 1.20.1 / Forge 47.x mod: no dependency on any squad/party mod.
Every player builds their own **personal loadout** by assigning an item to each of ten slots - six hotbar gear slots (main weapon / sidearm / throwable / gadget / gadget 2 / melee) and four armor slots (helmet / chestplate / leggings / boots) - from the death screen, but only from the items an OP has **whitelisted for that specific slot**. Admins can additionally define **presets** through a GUI editor, which a player can apply to their own loadout as a starting point and keep tweaking slot by slot. Whatever the player's personal loadout currently holds is auto-equipped into hotbar slots 0-5 and the armor slots on every respawn.

The gadget slot can also hold placeable **resupply pack** gadgets (right-click to place, stays until broken or its lifetime runs out): the health pack heals nearby allies almost instantly, and the ammo pack lets each ally change their loadout once. Ammo resupply optionally hooks into TACZ/SuperbWarfare if installed (see [Design Notes](#design-notes)), including picking a **specific TACZ gun** (not just a generic gun item) for a loadout slot. **Gadget 2** is a second, identical gadget slot - same whitelist/ammo-grant mechanics, just a separate OP-curated allow-list from the first gadget slot. The four **armor slots** (helmet/chestplate/leggings/boots) work exactly like the gear slots - OP-whitelisted per slot, equipped via `player.setItemSlot` instead of a hotbar index - so a preset or personal loadout can pin a player's armor too, not just their held items. To change your loadout without dying, place a [**Loadout Station**](#loadout-station) block instead.

## License

GNU General Public License v3.0 (GPL-3.0-only). Full text in [`LICENSE`](LICENSE).

## Commands

All `/class` commands are for OPs (level 2+). Players do everything on the mod's screens (loadout station, locker, ammo box, death screen, shop); none of it can be typed in chat. Changes are saved as you pick them and put on once, when you leave the screen, if you are within 8 blocks of a loadout station or opened an ammo box; anywhere else they apply on the next respawn. Protected items that are also ammo grants or spawn kit items are only topped up to the granted amount.

| Command | Description | Permission |
|---|---|---|
| `/class force select <players> <id>` | Apply a preset to another player's loadout and equip it immediately (inventory clear + ammo grants included, same as any other immediate equip) - the target doesn't do anything themselves  Accepts entity selectors, e.g. `@a` or `@a[team=red]`. | OP (level 2+) |
| `/class force assign <players> <slot> <item>` | Force-set a single slot (any of the ten, including armor) of another player's loadout and equip it immediately - the single-slot counterpart to `force select`, for touching up one item without overwriting the rest with a whole preset. Bypasses that slot's whitelist, same as presets in general  Accepts entity selectors, e.g. `@a` or `@a[team=red]`. | OP (level 2+) |
| `/class editor` | Open the preset editor GUI | OP (level 2+) |
| `/class force` | Open the force-loadout editor GUI - a front end for `force select`/`force assign` (type a target player's name, then click a preset's Apply button or a slot icon) | OP (level 2+) |
| `/class preset <id> name <name...>` | Create a preset (empty slots) or rename an existing one, keeping its slots | OP (level 2+) |
| `/class preset <id> slot <icon\|main\|sidearm\|throwable\|gadget\|gadget2\|melee\|helmet\|chestplate\|leggings\|boots> <item>` | Set one slot (or the icon) of an already-created preset; `minecraft:air` clears it. The editor's Save button sends one `save` plus eleven `save_slot` commands rather than one big command, since a held-item variant id across eleven slots could exceed the 256-character limit on chat/command packets | OP (level 2+) |
| `/class preset <id> delete` | Delete a preset | OP (level 2+) |
| `/class whitelist` | Open the slot-whitelist editor GUI | OP (level 2+) |
| `/class whitelist add <slot> <item>` | Add an item to a slot's whitelist (sent by the whitelist editor, not typed by hand) | OP (level 2+) |
| `/class whitelist remove <slot> <item>` | Remove an item from a slot's whitelist | OP (level 2+) |
| `/class ammo <slot> <item> <ammoItem> <count>` | Add (or, with `count 0`, remove) one ammo grant entry on an already-whitelisted item: equipping it (on respawn, or immediately via the loadout station/locker) also gives `count` of `ammoItem` into the player's general inventory. An item can have any number of these, one per distinct `ammoItem` - this only ever touches the one `(item, ammoItem)` pair given, leaving any other ammo grants on that item alone (sent by the whitelist editor's ammo popup, not typed by hand) | OP (level 2+) |
| `/class whitelist disable` | Temporarily let any item be assigned to any slot, without touching the whitelists themselves - for events/testing. Also lets an item that's since fallen off its slot's whitelist keep equipping normally (see "Design notes") | OP (level 2+) |
| `/class whitelist enable` | Re-enable whitelist enforcement after a `disable` | OP (level 2+) |
| `/class protect` | Open the protected-items editor GUI | OP (level 2+) |
| `/class protect add <item>` | Add an item to the protected-items list (sent by the editor, not typed by hand) | OP (level 2+) |
| `/class protect remove <item>` | Remove an item from the protected-items list | OP (level 2+) |
| `/class spawnkit` | Open the spawn kit editor GUI | OP (level 2+) |
| `/class spawnkit add <item> <count>` | Set (or update) a spawn kit entry: every respawn now also grants `count` of `item`. `count 0` removes the entry (sent by the editor, not typed by hand) | OP (level 2+) |
| `/class spawnkit remove <item>` | Remove an item from the spawn kit | OP (level 2+) |
| `/class hammerblocks` | Open the hammer AOE block-whitelist editor GUI | OP (level 2+) |
| `/class hammerblocks add <block>` | Add a block type to the hammer AOE whitelist (sent by the editor, not typed by hand) | OP (level 2+) |
| `/class hammerblocks remove <block>` | Remove a block type from the hammer AOE whitelist | OP (level 2+) |
| `/class guardspawner <x> <y> <z> config <entityType> <delaySeconds>` | Configure the guard spawner block at that position: entity type to (re)spawn and respawn delay in seconds (sent by the editor, not typed by hand) | OP (level 2+) |
| `/class guardspawner <x> <y> <z> facing` | Make that guard spawner's entities face the way you are looking (sent by the editor) | OP (level 2+) |
| `/class guardspawner <x> <y> <z> test` | Spawn that guard spawner's entity right now, replacing the current one (sent by the editor) | OP (level 2+) |
| `/class guardspawner <x> <y> <z> item add <item>` | Add an item to that guard spawner's item list (given to the spawned entity's item-handler capability on spawn) | OP (level 2+) |
| `/class guardspawner <x> <y> <z> item remove <item>` | Remove an item from that guard spawner's item list | OP (level 2+) |
| `/class guardspawner pause` | Stop every guard spawner's watch/respawn tick globally, without touching any per-block config | OP (level 2+) |
| `/class guardspawner resume` | Resume guard spawner ticking after a `pause` | OP (level 2+) |
| `/class guardspawner clear` | Despawn every currently-loaded entity any guard spawner has ever spawned, in every dimension (pair with `pause` first if they shouldn't just come back) | OP (level 2+) |
| `/class guardspawner template <id> save <entityType> <delaySeconds> <name...>` | Create a named template (empty item list) or rename/reconfigure an existing one, keeping its items (sent by the Templates screen, not typed by hand) | OP (level 2+) |
| `/class guardspawner template <id> item add <item>` | Add an item to a template's item list | OP (level 2+) |
| `/class guardspawner template <id> item remove <item>` | Remove an item from a template's item list | OP (level 2+) |
| `/class guardspawner template <id> delete` | Delete a template (doesn't affect any spawner it was already applied to) | OP (level 2+) |
| `/class guardspawner <x> <y> <z> template <id>` | Overwrite the spawner at that position with a template's entity type, delay and item list wholesale | OP (level 2+) |
| `/class price` | Open the shop price editor GUI | OP (level 2+) |
| `/class price <item> <cost>` | Set (or, with `cost 0`, remove) an item's shop price in points (sent by the editor, not typed by hand) | OP (level 2+) |
| `/class export <name>` | Write the admin settings to `classloadout/<name>.snbt` in the game directory, overwriting an existing file (the message says so) - see [Export / Import](#export--import) | OP (level 2+) |
| `/class import <name>` | Replace the admin settings with that file's; the current ones are first saved as `backup-before-import` | OP (level 2+) |
| `/class transfer` | Open the export/import GUI | OP (level 2+) |
| `/class attachments` | Open the allowed-attachments editor GUI - see [Gun Attachments](#gun-attachments) | OP (level 2+) |
| `/class attachments add\|remove <id>` | Allow or disallow one TACZ attachment (sent by the editor) | OP (level 2+) |
| `/class attachments all\|none` | Allow every TACZ attachment, or none | OP (level 2+) |
| `/class attachments price <id> <points>` | Set the point price for unlocking an attachment (`0` = free; the editor's right-click) | OP (level 2+) |
| `/class attachments price type <type> <points>` | Set the price of every TACZ attachment of one type (`scope`, `muzzle`, `stock`, `grip`, `laser`, `extended_mag` or `all`; `0` clears) | OP (level 2+) |
| `/class sale <count> <percent>` / `/class sale off` | Daily shop sale: how many priced items are reduced each day and by how much (1-99) - see [Shop](#shop) | OP (level 2+) |
| `/class usage` / `/class usage reset` | Open the usage statistics screen, or clear the counts - see [Usage Statistics](#usage-statistics) | OP (level 2+) |
| `/class points add <player> <amount>` | Add `amount` points to an online player's balance (negative to deduct); floored at 0 | OP (level 2+) |
| `/class points set <player> <amount>` | Set an online player's point balance exactly | OP (level 2+) |

Item arguments accept any registered item id; `minecraft:air` is the "unset" sentinel.

**Every slot's whitelist starts empty**, meaning players can't self-assign anything to that slot until an OP adds at least one item via the whitelist editor. Presets aren't whitelist-restricted (an OP already has full control over what goes into one via the preset editor). Ammo grants are optional and per whitelist entry - most items have none. **The protected-items list also starts empty**, meaning [Death Behavior](#death-behavior)'s inventory clear affects everything until an OP exempts specific items.

## GUI

- **Loadout screen** (press **Loadout** in the top-right corner of the vanilla death screen): "My Loadout" shows your six gear slots plus, below them, your four armor slots, all as clickable icons - click one to open an item-grid picker (search box + scrollable grid, restricted to that slot's whitelist) and assign that slot directly. A slot an OP has locked (see `force assign`) is outlined **red** - clicking it still opens the picker, but the server rejects the change with a message. Below that, "Presets" lists whatever the admin has defined, each with an **Apply** button that copies its ten items into your own loadout (you can keep editing individual slots afterward - applying a preset is just a starting point, not a lock).
- **Preset editor** (`/class editor`, OP only): left column lists existing presets with Edit/Delete; the right column edits one preset's name, icon, six gear slots and four armor slots. The preset editor's item picker is **unrestricted** (all `tacz`/`superbwarfare`/`minecraft` items) since an OP already needs permission to reach it. Save commits the whole preset in one atomic command; nothing reaches the server until you press it.
- **Force-loadout editor** (`/class force`, OP only, also reachable via a button in the preset editor): two fields at the top - a target player name and a vanilla scoreboard team name - then either click a preset's **Apply** button (`force select` - all ten slots, not whitelist-restricted, same as presets in general) or click a slot icon to open an item picker for just that one slot (`force assign`), restricted to that slot's whitelist - the same choices the target's own loadout screen would offer them. A non-blank **team name wins over the player name** (`forceselectteam`/`forceassignteam` - every currently-online member of that team); with both fields blank, it applies to **every online player** instead (`forceselectall`/`forceassignall`). The slot icons only show what you've force-assigned from this screen this session, not the target's actual current loadout (their loadout isn't synced to your client).

  Every force-assigned/force-selected slot also **locks**: the affected player(s) can no longer change that slot themselves (changes on the loadout screen fail or skip over it with a message) until an OP frees it again by force-assigning `minecraft:air` to that same slot. This lets an OP pin specific gear (e.g. a required helmet for an event) without a player being able to swap it back out from their own loadout screen.
- **Whitelist editor** (`/class whitelist`, OP only, also reachable via a button in the preset editor): ten slot tabs across the top (six gear, four armor); pick a slot, then click any item in the grid to toggle it in/out of that slot's whitelist (whitelisted items are outlined green). This is what actually powers the player-facing loadout screen's item picker. **Right-click** a whitelisted item to open the ammo grant popup (whitelisting it first if needed) - it lists that item's current ammo grants as a small icon grid (click an icon to remove that entry), plus a picker + count field to add another. An item can carry any number of distinct ammo grants (e.g. two different magazine types for the same gun); an orange corner marker in the main grid shows which items have at least one.
- **Protected-items editor** (`/class protect`, OP only, also reachable via a button in the preset editor): a single grid (no slot tabs - this is one global list) where clicking an item toggles it in/out of the protected-items list (outlined orange). See [Death Behavior](#death-behavior) for what this list is for. The protected-items, spawn kit, hammer blocks and attachments editors have an **Added** tab next to the search box that lists only what's already registered (including other mods' items the grid doesn't offer); the price editor has the same as an on/off filter for priced items.
- **Spawn kit editor** (`/class spawnkit`, OP only, also reachable via a button in the preset editor): another single grid (outlined blue, with the count shown in the corner of each included cell). Click an item to add it at a count of 1 or remove it; **right-click** to open a small popup and set an exact count. See [Spawn Kit](#spawn-kit) for what this is for.
- **Hammer blocks editor** (`/class hammerblocks`, OP only, also reachable via a button in the preset editor): a single grid of **block** types (outlined red) instead of items - unlike every other picker in this mod, which lists gear. See [Hammer Area-of-Effect](#hammer-area-of-effect) for what this is for.
- **Price editor** (`/class price`, OP only, also reachable via a button in the preset editor): another single grid (outlined gold, price shown in the corner of each priced cell) - but unlike every other picker here, its pool is **only items already whitelisted for at least one slot** (plus anything already priced, so a price stays manageable even after its whitelist entry is removed), not the full item catalog - pricing something no slot can ever select doesn't make sense. Same mod-category tabs as the whitelist editor. Click an item to price it at 1 point or remove its price; **right-click** to open a small popup and set an exact cost. See [Shop](#shop) for what this is for.
- **Shop screen** (button in the loadout screen, everyone): point balance top-right, then two rows of tabs by **loadout slot** (All + the six gear slots, then the four armor slots) rather than mod namespace - what matters when shopping is which slot an item goes into, and a priced item shows under every slot it's whitelisted for. Below that, a grid of every priced item in the selected slot (or all of them, on "All"). Click an unowned, affordable one to buy it (permanent unlock); owned items are outlined green and read "Owned", unaffordable ones are outlined and priced in red. Buying doesn't equip anything - go back to the loadout screen to assign the now-unlocked item to that slot.
- **Equips immediately, and again on every respawn**: `assign`, `select` and `clear` all write your personal loadout's ten items straight into **hotbar slots 0-5** (main/sidearm/throwable/gadget/gadget2/melee order) and the four **armor slots** (helmet/chestplate/leggings/boots) the moment you pick something at a station (see [Commands](#commands)) - no need to die first, whether you changed it from the death screen, from [the Loadout Station](#loadout-station) while alive. The same overwrite also happens unconditionally on every respawn once you've touched your loadout at least once, so it prevents duplicate gear if `keepInventory` is on. A player who has never touched their loadout is left alone. Missing items (e.g. a slot referencing a mod that isn't installed) are silently left empty rather than crashing. A slot whose saved item has since been removed from that slot's whitelist is treated the same as an empty slot (equips nothing, grants no ammo) rather than keeping the stale item forever - it comes back on its own if the item is re-whitelisted. **Ammo grants fire on every equip**, immediate or on respawn - re-assigning the same item while alive re-grants its ammo each time, by design (see [Loadout Station](#loadout-station)). If the equipped item has one or more ammo grants attached, each one's ammo is added (not overwritten - it stacks with whatever the player already has) to the player's general inventory, dropping any overflow that doesn't fit.

## Death Behavior

If `death.clearInventoryOnDeath` is on (default), a player's **entire inventory** (main inventory, armor, offhand) is wiped on every respawn, except items on the OP-curated **protected-items list** (`/class protect`, matched by base item type - enchantments/NBT/count don't matter). This runs before the personal loadout is re-equipped into hotbar slots 0-5 and the armor slots, so loadout gear always comes back regardless of this setting - it only affects everything else the player was carrying. The same clear also runs on the loadout station/locker's **immediate** equip (assigning/selecting/clearing while alive) - re-visiting one behaves exactly like a respawn, not just a ten-slot swap over whatever else is in the inventory.

This is meant to pair with the vanilla **`keepInventory` gamerule turned on**: with it on, nothing is lost to death drops, but without this feature loot would otherwise just pile up across deaths forever. With `keepInventory` off, everything drops on death as in vanilla except protected items, which the player gets back on respawn. Protected items sitting in a loadout slot (hotbar 0-5, armor) stay there if the loadout leaves that slot empty, and otherwise move to a free inventory slot instead of being overwritten. The exception is loadout gear itself: a protected item that is also the player's own loadout item (or whitelisted for that slot) is replaced as usual. A TACZ gun or ammo type picked in the editor is matched by its own gun/ammo id.

Same "never touched their loadout" exemption as the equip behavior above: a player who has never run `assign`/`select`/`clear` is left alone entirely, clear included.

## Spawn Kit

The **spawn kit** (`/class spawnkit`) is a flat list of item/count pairs that get given to **every player, on every respawn, unconditionally** - not tied to the loadout system at all. Unlike the personal loadout's ten slots, it doesn't need whitelisting, self-assignment, or even the player having ever touched `/class` - it always applies, the same for everyone, like a fixed starting kit.

- Granted via the same additive `giveOrDrop` mechanism as ammo grants: it stacks with whatever the player already has and drops any overflow that doesn't fit, rather than overwriting anything.
- Granted after the [Death Behavior](#death-behavior) inventory clear and the loadout equip, so spawn kit items always survive that same respawn regardless of `death.clearInventoryOnDeath` - there's no need to also add them to the protected-items list for that.
- Resolved through the same `ItemResolver` as everything else, so an entry can point at an already-registered exact item variant id (see the whitelist editor's "Add Held Item"), not just a bare item type - though the spawn kit editor itself doesn't have its own button to mint a new variant, unlike the ammo grant popup.
- The spawn kit list starts empty, meaning it has no effect until an OP adds at least one entry.

## Shop

Lets players spend an OP-granted points balance to permanently unlock specific gear before they can self-assign it - a purchase layer independent of, and on top of, slot whitelisting.

- **Points are a brand-new currency, not tied to any vanilla scoreboard.** An OP grants them with `/class points add|set` - there's no automatic way to earn points yet (no kill/objective hook), so for now an OP (or an external system driving the command) is the only source.
- **Purchases are permanent unlocks, not per-equip charges.** Buying in the Shop spends points once; from then on that item can be self-assigned by that player forever, the same as if it had never been priced. There's no way to "sell back" an item or refund points.
- **Independent of whitelisting.** An OP still separately whitelists which slots an item is even eligible for (see [Commands](#commands)); pricing an item doesn't whitelist it anywhere, and whitelisting an item doesn't require pricing it. A priced item that's never been added to any slot's whitelist can be bought but never equipped anywhere - both gates have to pass.
- **Unpriced items need no purchase**, exactly like before this system existed - `/class price item 0` (or never pricing it) means "free once whitelisted."
- **Enforced the same way as whitelisting**: the assign action rejects a not-yet-bought priced item server-side, and the equip-time re-check (respawn, or immediate equip via [Loadout Station](#loadout-station)/locker) silently treats a saved-but-unpurchased slot as empty - so pricing an item an OP already forgot they'd assigned to a player doesn't crash anything, it just stops equipping until bought.

**Daily sale.** `/class sale <count> <percent>` (or the **Sale** button in the price editor) reduces `count` priced items by `percent` every day; it is off by default. The items are picked from the day and the price list alone, so everyone sees the same ones and a restart changes nothing; a day starts at 08:00 server time. The sale price is rounded up and never below 1. The shop lists sale items first with the price in aqua, the tooltip gives the normal price, and a **Sale** tab shows only them. Attachment prices are not affected. The two settings are exported/imported with the other admin settings.

**Trying guns out.** On one of `shop.trialTeams`, right-clicking an unpurchased gun gives a trial copy and opens its parts screen: every allowed part can be fitted for free, and each change replaces the trial copy with a full one. The choices are kept for when the gun is bought, but parts not paid for stay off the real gun. Guns already in the loadout have a **Try it** button on their attachment screen. Parts can't be taken off a trial copy, and it is removed with the other trial items.

**Surprise me.** The first line of the loadout screen's Presets tab picks something at random for every slot, from what is whitelisted there and the player may equip. Locked slots and slots without a whitelist stay as they are. Until something else is changed, **Undo surprise** right below brings the previous loadout back, however often it was pressed.

**Presets with items you can't equip.** A slot whose item isn't bought, is banned, isn't whitelisted for that slot or no longer exists keeps what it has instead of ending up empty, and chat says which slots those are.

## Hammer Area-of-Effect

Breaking a whitelisted block (`/class hammerblocks`) with a **SuperbWarfare hammer** (any tier - matched via the generic `#forge:tools/hammer` item tag, not a hard SuperbWarfare dependency) also destroys every other whitelisted block within `hammer.hammerAoeRadius` blocks, like a small explosion - but limited to block types an OP has explicitly approved, so it can't be turned into a terrain-griefing tool.

### Guard Spawner

The `classloadout:guard_spawner` block watches for a specific entity type near itself and respawns it at the first air block above the block after a configurable delay if it goes missing (dies, despawns, etc.) - useful for keeping a SuperbWarfare vehicle guard post populated without manual intervention. Right-clicking it (OP only) opens a config GUI: entity type (any registered entity id), respawn delay in seconds, and a list of items given to the spawned entity via its Forge item-handler capability (e.g. a vehicle's battery/ammo slots) if it exposes one. Every player is notified in chat when a guard respawns. Breaking the block drops itself and clears its configuration. Config isn't broadcast to every client like the other OP editors - only the player who right-clicks the block ever needs its data. A **Templates** button opens a small list of named, reusable configs (entity type, delay, items) an OP has saved from any spawner - **Apply** copies one onto the spawner currently being edited (entity type/delay overwritten, item list replaced wholesale), and the editor's own fields (as currently typed, not just what's been Saved) can be saved as a new template at any time. Templates aren't tied to any block position, so several spawners can share the same setup without retyping it each time; deleting a template doesn't touch any spawner it was already applied to.

The configured items aren't just a one-time spawn gift: every watch tick (once a second) re-checks the guard's item-handler slots and tops up anything that's empty. This is meant to stop a player from permanently emptying out, say, a creative ammo box via the vehicle's own inventory GUI - it can be pulled out for a moment, but it's back within a second, so it can't be walked off with. It only refills empty slots (never stacks more into an already-occupied one), so it can't be farmed into a pile either.

A vehicle a player has ridden is removed once no player has been in it for `guardSpawner.abandonedSeconds` (default 120, 0 = off), wherever it was left, and the spawner brings a new one after its delay. A vehicle nobody has ridden yet stays. It simply disappears (no explosion), along with anything stored in it. Its last rider is told in chat 30 seconds before and above the hotbar for the last 10. A vehicle someone logged out in counts too: if its replacement is out by the time they return, the old one is gone.

The spawned entity faces the way you were looking when you placed the block, in 16 steps. To change it later, look the way it should face, open the editor and press **Face where I look**; it applies from the next spawn. Spawners placed before this option keep facing south.

**Save & test spawn** in the editor saves the fields and spawns the entity at once, even while spawners are paused. It replaces the current one, unless a player is in it, and is then the spawner's regular entity.

While a spawner waits to respawn, a floating text above it shows what comes back and in how many seconds. It is hidden while spawners are paused.

`/class guardspawner pause`/`resume` stop and restart every spawner's watch/respawn/refill tick globally, and `/class guardspawner clear` despawns every currently-loaded guard-spawned entity in every dimension - useful for ending an event without waiting for delays to expire.

- The block actually being broken must **also** be on the whitelist, or nothing extra happens at all - the hammer just behaves like a normal tool against anything not on the list.
- Bonus blocks are destroyed with normal drops (respecting the hammer's own enchantments, e.g. Fortune/Silk Touch), not skipped or voided.
- `hammer.hammerAoeRadius` (default 1) is a cube radius around the broken block; set it to 0 to disable the area effect entirely while keeping the whitelist config in place.
- The hammer-blocks whitelist starts empty, meaning hammers behave as ordinary tools until an OP adds at least one block type.
- Because the check is a plain item tag, this also works with any other mod's item that opts into `#forge:tools/hammer` - SuperbWarfare isn't hardcoded, just the mod this was built for.

## Usage Statistics

The mod counts, per slot, how often each item is brought into a life: every equipped, non-locked slot counts once when its item differs from what was already counted for that player since the last respawn, so refilling the same kit doesn't count twice. A counted gun also counts each attachment installed on it. `/class usage` (or the **Usage** button in the preset editor) shows a list per slot and one for attachments, sorted by count with each item's share; click a row to set its price. **Reset** (press twice) or `/class usage reset` clears the counts. They are saved with the world, not exported.

## Export / Import

`/class export <name>` writes the admin settings (presets, team kits, whitelists and the on/off switch, ammo grants, held-item variants, protected and banned items, spawn kit, hammer blocks, shop prices, guard spawner templates, allowed attachments and their prices) as readable SNBT to `<game dir>/classloadout/<name>.snbt`; names are `A-Z a-z 0-9 _ -`, up to 64 characters. Player data (loadouts, points, purchases, presets, locks, applied team kits) and guard spawner positions are never written or changed. `/class import <name>` replaces exactly the settings the file contains (missing ones keep their value) and syncs everyone; a malformed file or one from another Minecraft version is refused without changing anything. Before each import the current settings are saved as `backup-before-import`, which can itself be imported to undo. Changed team kits are re-applied to online members right away.

In game, use the preset editor's **Export/Import** button (or `/class transfer`): type a name and press **Export**, or press a file's **Import** twice.

## Gun Attachments

With TACZ installed, players can customize their loadout guns with attachments an OP has allowed (none are, by default): use the preset editor's **Attachments** button or `/class attachments`. In the loadout screen a gun with at least one fitting attachment gets a **Mods** button, opening a row per attachment type; the "-" cell goes back to the gun as the OP defined it. Choices are remembered per gun id, so they follow you across slots and presets. The same rules as `assign` apply (locked slots, whitelist, shop, ammo box); force-assigned and team kit slots are never modified, and guns with TACZ's attachment lock or a built-in attachment type can't have it changed. A loadout gun that got attachments this way is locked for TACZ's own refit screen, so parts can't be moved to another gun.

**Unlocking.** An OP can price attachments (right-click in the editor, or `/class attachments price`); unpriced ones are free. Priced ones are bought with points **per gun**: a scope unlocked for one rifle stays locked on another (OP-made variants of a gun share its unlocks). A locked attachment can still be chosen (orange outline) but is left off the gun until the **Unlock N (X pt)** button buys every chosen locked part at once. Until you buy a chosen part, the unlocked part it would replace stays on the gun (green outline).

**Customs.** Each gun keeps up to three customs, tabs 1 to 3 at the top of the screen. The one in use saves itself on every change; switching keeps the others. A received code only replaces the one in use.

**Stats.** The **Stats** tab shows the stats panel of TACZ's refit screen for the current custom, with the part under the cursor tried on (locked ones included). On a small window it covers the list instead.

**Sharing.** **Share** prints a 6-character code (click to copy) for the current gun's choices; **Receive code** replaces your own choices for that gun with them. Unlocks are not transferred: parts you own work at once, the rest stay empty until you buy them. If the gun is not in your loadout the choices are kept for when you equip it. Only the newest 1000 codes are kept, and codes and unlocks are not exported.

**Pricing by type.** The editor's tabs (All, Scope, Muzzle, ...) filter the grid; **Price all: <type>** sets one price for every attachment of that type, including those the search box hides.

**Presets.** Saving a personal preset also stores each gun's attachment choices, and a received code carries them. Applying it reuses a custom that already has that setup, else fills an empty one, else replaces the one in use. Parts you haven't bought are chosen but not installed; a message says how many and what they cost. Presets saved before this leave attachments alone.

**Comparing guns.** While picking an item for a loadout slot, hovering a TACZ gun shows a table above the bar comparing it with the gun now in the slot (damage, RPM, magazine, range, bullet speed, ADS, recoil, hip fire, weight), each with your own attachments; green is better, red worse. The numbers are those of TACZ's refit screen. On a small window the table shrinks and may leave out the last rows.

## Loadout Station

`classloadout:loadout_station` is a placeable block that lets you **change your loadout any time, without dying**. Right-click it to open the exact same `LoadoutScreen` as the death screen's Loadout button - purely client-side (the loadout data is already synced to the client), so this needs no new packet either.

- Whatever you assign/apply/clear in the screen lands in your hotbar right then - same immediate-equip behavior as the [GUI](#gui) section describes, just usable while alive instead of only from the death screen.
- Available from the creative inventory (Building Blocks tab). No crafting recipe yet - meant to be handed out by an OP (`/give`, etc.).
- Anyone can right-click it, no permission check (same self-service action as the death-screen button). Slot assignment itself still goes through that slot's whitelist as usual.
- Placeholder look: a plain cube textured with the vanilla crafting table's top texture (`minecraft:block/crafting_table_top`) on all six faces.

## Resupply Packs

Two placeable items, `classloadout:health_pack` and `classloadout:ammo_pack` - like any other item, an OP has to whitelist them for the `gadget` slot before players can assign and place them. These are entities, not blocks (no hitbox to walk into, no blockstate/model/loot-table plumbing needed) - the entity renders its own item's registered model (a full 3D Blockbench box, not a flat icon) resting on the ground via `ItemRenderer.renderStatic`, the same technique squadtp uses for its respawn beacon.

- Right-click a block face to place it there. Every `resupplyIntervalSeconds`, any player within `resupplyRadius` blocks is healed (health pack) or resupplied (ammo pack); it self-destructs after `packLifetimeSeconds` with no drop either way.
- A player can have at most `maxActivePacksPerPlayer` packs active at once (health + ammo combined); placing beyond that is rejected.
- Only 1 HP, and **anyone** can destroy it (not just the placing player) - there's no squad/team concept here, so it's a shared battlefield prop, not personal property.
- **Ammo resupply**: for TACZ, guns using its "dummy ammo" reserve mode (`IGun.useDummyAmmo()`, i.e. carrying a `DummyAmmo` NBT tag) get that internal reserve topped up directly. Every other gun - including TACZ's default magazine-fed stock guns (AK47, M4, ...), which are neither dummy-ammo nor `useInventoryAmmo()` - instead gets real ammo, resolved from the gun's own ammo id: a matching TACZ ammo box already in the player's inventory is topped up in preference to giving loose ammo items (up to the box's own capacity - it never overflows into loose ammo once full), and loose ammo items are only added when no matching box exists at all. For SuperbWarfare, all five ammo pools (handgun/rifle/shotgun/sniper/heavy) are topped up regardless of what's currently held. Neither mod installed → the ammo pack just does nothing (no crash).

## Configuration (`world/serverconfig/classloadout-server.toml`)

- `resupply.resupplyRadius` (default 4) - blocks around a pack that players are affected within
- `resupply.resupplyIntervalSeconds` (default 2) - seconds between each heal/ammo tick
- `resupply.resupplyHealthPerTick` (default 3) - health points (half-hearts) restored per tick by a health pack
- `resupply.resupplyAmmoPerTick` (default 10) - ammo units restored per tick by an ammo pack (see [Resupply Packs](#resupply-packs) for what "unit" means per weapon mod)
- `resupply.killAmmoDropAmount` (default 30) - ammo units restored by the pickup dropped when a player kills another player (0 disables)
- `resupply.packLifetimeSeconds` (default 20) - seconds before a placed ammo pack self-destructs
- `resupply.healthPackLifetimeSeconds` (default 10) - same, for the health pack
- `resupply.maxActivePacksPerPlayer` (default 1) - active packs (health + ammo combined) a player may have at once
- `resupply.ammoPackTeamWaypoint` (default false) - a placed ammo pack appears as a JourneyMap waypoint in the team color, only for the placer's vanilla team (or just the placer if teamless); needs JourneyMap on the client
- `resupply.ammoPackLarge` (default false) - a placed ammo pack is twice the size (model and hitbox)
- `death.clearInventoryOnDeath` (default true) - wipe the whole inventory on respawn except protected items; see [Death Behavior](#death-behavior)
- `hammer.hammerAoeRadius` (default 1) - cube radius around a hammer-broken whitelisted block that also breaks; 0 disables the area effect. See [Hammer Area-of-Effect](#hammer-area-of-effect)
- `guardSpawner.abandonedSeconds` (default 120) - seconds without a player after which a guard spawner's used vehicle is removed; 0 disables it. See [Guard Spawner](#guard-spawner).
- `shop.trialTeams` (default `["conquest_range"]`) - vanilla scoreboard team names whose members may right-click an unpurchased shop item to get a trial copy (+ that slot's ammo grants); trial items are removed once the player leaves those teams. Empty list disables trials

## Design Notes

- **Three independent things, two OP tools, one player screen**: a player's own personal loadout (self-service, always the source of truth for what gets equipped), OP-managed presets (a convenience "load this as a starting point" library, unrestricted), and OP-curated per-slot whitelists (what a player is allowed to self-assign). Presets are never themselves equipped - applying one just copies its items into the player's own loadout, and isn't checked against the whitelist (an OP already had to be OP to create it).
- **Server-side enforcement, not just a GUI filter**: the assign action re-checks the item against that slot's whitelist on the server before accepting it, so a modified client can't bypass what the item picker shows.
- **Shop purchases are a second, independent gate alongside the whitelist**: `LoadoutManager.canEquip(player, item)` checks whether a priced item has been bought, checked right next to `isWhitelisted` at both enforcement points (the assign action, the equip-time re-check) - an item needs to pass both to be self-service-equippable. Points/prices/purchases are their own `SavedData` maps (`points`, `itemPrices`, `purchasedItems`), untouched by and untouching the whitelist maps. Locked slots (OP force-assign) bypass both gates identically, for the same reason: an OP override has to actually take effect regardless of what a player has or hasn't bought.
- **Global whitelist kill-switch** (`/class whitelist disable`/`enable`): a single flag `LoadoutManager.isWhitelisted` checks first, so every enforcement point (the assign action, the equip-time re-check on every respawn/immediate-equip) is bypassed at once without touching any slot's actual whitelist contents - flip it back and the same whitelists apply again unchanged. Synced to every client so the loadout screen's item picker opens unrestricted (full catalog, like the preset editor) and no longer greys out a previously-whitelisted-only item while it's off. Doesn't affect `/class ammo` (still requires the item be genuinely whitelisted first) or force-assign (already bypasses the whitelist unconditionally, disable or not).
- **Server-authoritative, no C2S packets**: presets, whitelists and every player's personal loadout are `SavedData`, persisted with the overworld. Every mutation (`assign`/`select`/`clear`/`save`/`delete`/`whitelist add`/`whitelist remove`) goes through a `/class` command, validated server-side - there is no client-to-server packet to spoof. The item picker doesn't need a server round trip either: the item registry is already fully populated on the client after login, so it just filters `ForgeRegistries.ITEMS` (or the synced whitelist) locally.
- **One exception**: opening the preset/whitelist/protected-items/spawn-kit/hammer-blocks/force-loadout editor screens. `/class editor`, `/class whitelist`, `/class protect`, `/class spawnkit`, `/class hammerblocks` and `/class force` run on the server (permission-checked there), which then sends a tiny trigger packet back to that one client to open the screen - so the client never has to re-derive its own permission level.
- **Loadout/whitelist system: soft dependency, isolated the same way squadtp does it.** `compat/TaczCompat`/`compat/SuperbWarfareCompat` check `ModList.isLoaded(...)` and contain zero references to either mod's classes themselves; the actual API calls live in `compat/tacz/*`/`compat/superbwarfare/*`, only classloaded from inside the `isLoaded` branch. `build.gradle` declares both as `modCompileOnly` for this reason - never shipped, never required, but no longer purely string-based namespace matching.
- **TACZ guns aren't registered items - `ItemResolver` bridges the gap.** TACZ ships one generic item (e.g. `tacz:modern_kinetic_gun`) for every gun; the specific gun (AK47, M4, ...) is a `GunId` NBT tag resolved through TACZ's data-driven gun index (`TimelessAPI`), not a distinct registry entry. So a TACZ gun's "item id" as stored in a preset/loadout/whitelist is really a *gun id*, and every place that turns a stored `ResourceLocation` into a real `ItemStack` (icon rendering, respawn equip, the item picker's own grid) goes through `ItemResolver.resolve()`, which tries `TaczCompat.buildGunStack()` (via TACZ's `GunItemBuilder`) before falling back to a plain registered item. `ItemCatalog` adds every TACZ gun id (`TimelessAPI.getAllCommonGunIndex()`) to the pickable pool the same way. SuperbWarfare needs no such bridge - its weapons are ordinary registered items.
- **Ammo resupply**: the same `compat/tacz`/`compat/superbwarfare` modules also drive the resupply packs' ammo top-up (`TaczCompat.resupply`/`SuperbWarfareCompat.resupply`), sharing the guarded-classloading pattern above.

## Building & Running

Requires JDK 21 for Gradle itself (see `gradle.properties` → `org.gradle.java.home`); compiles against a Java 17 toolchain.

```
gradlew build         # -> build/libs/classloadout-<version>.jar
gradlew runServer      # dev server (run-server/)
gradlew runClient      # dev client, username "Dev1"
gradlew runClient2     # second dev client, username "Dev2" (separate game dir: run2/)
```

### Two-player test procedure

1. `gradlew runServer`, then `gradlew runClient` and `gradlew runClient2`. Op Dev1 on the server (`op Dev1`) so it can reach the editors.
2. On Dev1: `/class whitelist` → pick the `main` tab, click a couple of items to whitelist them; repeat for at least one other slot.
3. On Dev2: die, open **Loadout**, click the `main` slot icon and confirm only the items Dev1 whitelisted are shown (and that an un-whitelisted slot's picker is empty with the "nothing whitelisted yet" hint); assign one and confirm it lands in hotbar slot 0 immediately, even before respawning.
4. On Dev1: `/class editor` → create a preset (its item picker should show everything, not just whitelisted items), Save.
5. On Dev2: open **Loadout**, click **Apply** on the preset, respawn, confirm the items appear in hotbar slots 0-5 and the armor slots even if some weren't individually whitelisted (presets bypass the whitelist by design).
6. On Dev1: remove one of the earlier-whitelisted items via `/class whitelist`. Confirm Dev2's loadout screen no longer offers it, that the screen now shows that slot as empty (not the stale item), and that respawning equips nothing into that slot (and grants no ammo for it) - the saved assignment itself isn't cleared, so re-whitelisting the item makes it come back on its own without the player reassigning anything.
7. Whitelist `classloadout:health_pack` and `classloadout:ammo_pack` for the `gadget` slot, assign one to Dev2's loadout, respawn, place it, and confirm: nearby players heal/resupply on the configured interval, it disappears after `packLifetimeSeconds`, a second placement past `maxActivePacksPerPlayer` is rejected, and **either** player can destroy it in one hit (1 HP, no friendly-only restriction).
8. With TACZ installed: `/class whitelist` → `main` tab → confirm individual gun names (e.g. `tacz:ak47`), not just the generic gun item, appear in the grid and can be whitelisted; assign one to a loadout, respawn, and confirm the correct specific gun (not an empty/unconfigured one) lands in hotbar slot 0.
9. Give Dev2 a `classloadout:loadout_station` (creative inventory or `/give`), have them place and right-click it while alive, and confirm: the same Loadout screen opens as the death screen's button, assigning a different item swaps it into their hotbar immediately while still alive (no respawn needed), and any ammo grant on that item fires immediately too (no respawn needed - re-assigning the same item repeatedly re-grants its ammo each time, by design).
10. Turn on the `keepInventory` gamerule (`/gamerule keepInventory true`). On Dev1: `/class protect` → click a couple of items to protect them. On Dev2: pick up some unrelated junk items plus one of the protected items, then die and respawn; confirm the junk is gone, the protected item survived, and the loadout's ten items (hotbar and armor) came back as usual. Toggle `death.clearInventoryOnDeath` off and repeat - confirm nothing gets cleared this time.
11. On Dev1: `/class spawnkit` → left-click an item to add it at count 1, right-click it and set a different count, then Save. On Dev2 (even one who has never touched `/class` at all): respawn and confirm the spawn kit item(s) show up with the right count, stacking with whatever they already had. Remove the entry from the spawn kit and confirm the next respawn no longer grants it.
12. With SuperbWarfare installed: give Dev2 a hammer (e.g. `/give Dev2 superbwarfare:hammer`). On Dev1: `/class hammerblocks` → whitelist a common terrain block (e.g. `minecraft:stone`). Have Dev2 break a whitelisted block with the hammer and confirm the surrounding whitelisted blocks within `hammerAoeRadius` also break (with drops), while non-whitelisted neighbors are untouched; then confirm breaking a *non*-whitelisted block with the same hammer does nothing extra (normal single break only).
13. On Dev1: `/class whitelist` → whitelist an item for `main` that Dev2 hasn't unlocked yet; `/class price` → price that same item at, say, 10 points. On Dev2 (0 points): open **Shop**, confirm the item shows its price in red (unaffordable). On Dev1: `/class points add Dev2 10`. On Dev2: confirm Shop now shows the item as affordable, click it to buy, confirm it turns green/"Owned" and the balance drops to 0; open **Loadout** and confirm assigning that item to `main` now succeeds and equips immediately. On Dev2: confirm the Shop now shows that item as owned. On Dev1: whitelist and price a *second* item for `main` that Dev2 hasn't bought, and confirm Dev2's the assign action for it fails with the not-purchased message even though it's whitelisted.
14. With TACZ installed: on Dev1 allow a scope (`/class attachments`), right-click it and set a price of 10, and whitelist two guns for `main` that accept it. On Dev2 (0 points) choose the scope on gun A: orange outline, red unlock button, no scope on the held gun. After `/class points add Dev2 10` press **Unlock**: balance 0, scope on the gun. Choose it on gun B and confirm it is locked there. Press **Share** on gun A, then on Dev1 use **Receive code** with that code: the choice appears locked with the total price. Confirm a wrong code is refused.

`build.gradle` pulls TACZ/SuperbWarfare (and their required Kotlin/GeckoLib/Curios chain) both as `modRuntimeOnly` (so dev clients/servers actually have the mods loaded to test against) and `modCompileOnly` (so the compat classes can compile against their real APIs); neither is required to build or ship the mod itself.

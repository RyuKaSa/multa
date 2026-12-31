# multa

A companion player for everyone, in solo worlds and on servers: Fabric and NeoForge, Minecraft 26.1.2, 26.2, 26.3 and 26.4.1. New here? [First steps](GUIDE.md)

You bring it with `/multa spawn` and talk to it in the chat:

> **You:** multa, chop 32 logs and put them into the chest at home
>
> **multa-1:** Done, 34 oak logs are in the chest next to the door.

multa is a real player in the world, made by the server itself: no second account, no second game. It understands simple English orders by itself. With a key for a language model you can talk to it freely, and the model decides what to do. The mod does the work: walking, mining, crafting, smelting, sorting chests, farming, building, trading, guarding, fighting. It can also live a life of its own, alone or in a village with others. It gets hungry, needs tools and can die, like everybody else.

## New in 1.16.0

Mostly repairs, after watching a multa at work in a real, lived-in base.

**New**

- **Forgetting in one step:** `multa, forget all mines` or `multa, forget everything`, also without a key. It keeps its home, your rules, whose multa it is, and the protection of what players built. Before it forgets everything, it saves a copy in `<world>/multa/forgotten`.
- **Mining where you say:** name a place `mine`, mark a spot or give a position, and it digs there. Without a word from you it takes the place you named mine before its own old mines.
- **Sorting chests:** each kind of thing gets a chest of its own, by sign, by what you told it, or by where most of it already lies. It does the same the next time.
- **It shows what it means:** a glow on the chest, block or field it works on, white sparks for marks and plans, flames over a villager it cannot reach. `/multa set lights off` turns that off.

**Fixed**

- **Walking:** it gets up slabs and stairs, over carpets, and through trapdoors and ladders with a trapdoor on top. It reaches villagers who stand in fields or stalls, and jumps onto fields less often. It no longer builds bridges into nowhere.
- **Blocks left behind:** it takes down the steps it set under itself, and near named places fills the holes it dug. It avoids digging and placing there as long as there is another way.
- **Mines:** it finds the mine you named instead of walking off to new land, and no longer starts a new staircase at the surface when you want it to dig in a cave or a room below.
- **Trading:** it asks only villagers whose job deals in the thing. It remembers offers for a day, and leaves somebody it cannot reach alone for a day instead of trying again and again.
- **Farming:** if the hoe does not work on a block from above, it tries from the side. It looks for ground near water first, and says why if it cannot make a field.
- **Nights:** long work pauses for the bed and goes on in the morning. It skips beds it cannot get into, and a guard goes to bed too when you do.
- **Fighting:** it hits creepers from further away. It no longer runs after a monster it cannot reach over and over. The count of killed monsters works in guard mode too.

**Known flaws**

- On large buildings a few blocks of scaffolding can stay behind.
- Without armour, several skeletons at once or a creeper close by can still kill it.
- Companions that all said yes to a home at the same spot protect it against each other. For a village, answer no, or take the homes away with `/multa place remove home-2` and so on, then let them live there.

## Installing

- Download the jar for your Minecraft version and your loader from the [releases](https://github.com/RyuKaSa/multa/releases/latest), for example `multa-1.16.0+26.3-fabric.jar`.
- Put it (on Fabric also [Fabric API](https://modrinth.com/mod/fabric-api)) into the `mods` folder of your game (solo) or of the server. **Other players need nothing.**
- **A key is optional.** Without one, multa understands simple English orders. With one it understands any sentence and plans longer tasks. The mod is set up for [OpenRouter](https://openrouter.ai). Any address that speaks the OpenAI chat format works, also a free model on your own computer (`/multa url`).

## First steps

1. `/multa spawn` brings your multa, or a Multa Bell: craft it from 5 gold ingots, a stick and an iron nugget, then right-click. Sneak and right-click sends it away.
2. It asks if this is its home. If you say yes, it comes back there after dying, and it protects the place.
3. Write `multa, …` in the chat. If there are several, use the number: `multa-2, come here`.
4. You can talk to it while it works. With a key it keeps working and answers, and only changes its job if you want that. `multa stop` stops it at once. `/multa despawn` sends it away. It comes back where it left, with everything it had.
5. To talk to it freely, type `/multa key`.

## Simple orders, without a key

`chop 20 wood`, `mine 10 iron`, `make a stone pickaxe`, `bring me 5 bread`, `kill 3 zombies`, `guard me`, `follow me`, `come here`, `stay here`, `go home`, `go to 100 64 -20`, `farm`, `farm sugar cane`, `farm sugar cane without stopping`, `plant sugar cane`, `repair the pickaxe`, `fish`, `sort the chests`, `put everything in the chest`, `sleep`, `eat`, `remember this place as farm`, `forget all mines`, `forget everything`. Join them with "and". Near a home or named place it takes trees and stone only if you add "here": `chop 10 wood here`. If it does not understand a part, it does nothing.

`/multa help` lists everything.

## Who may do what

- **Everybody** can have one multa, talk to it, and see usage, status, places and rules. Admins can allow a player more: `/multa allow <player> <number>`, then `/multa spawn new`.
- What you say to your own multa is an order. What others say to it is a proposal: it may agree, refuse or ask for something in return. `/multa set share on` lets everybody give orders to every multa.
- **Everybody** can also give a private key. Only their own multa uses it, only they can then give it tasks, and it has its own limit a day (`/multa limit`).
- **Admins** set the shared key, the model, the budget, the places and the rules (`/multa rules`, `/multa set <rule> <value>`). Admins are the host of a solo world or the operators of a server. `/multa admin add <player>` limits this to named players.

## A life of its own

`/multa live here`, or `multa, live your own life at the meadow`: from then on it decides for itself what to do, writes a diary (`/multa diary`), farms, builds, digs, explores, and sleeps at night. It stays in the world when you leave. The model is asked only now and then for a plan; the mod carries it out. Without a key it does small work around the place. `/multa come` calls it back.

- **Villages:** multas that live near each other talk, make plans and promises, share their chests and build together.
- **Companions and villagers:** a companion goes with one player. A villager has no boss and helps whoever it wants to. Ask a villager to follow you and it becomes your companion; `/multa release` lets it go again. After 7 days without you it becomes a villager by itself.
- **It sees places:** it can measure a room or a site, and you can show it spots with `/multa mark`.

## Staying alive

It looks after itself without the model: it eats, cooks, fishes, picks ripe crops or hunts when it runs out of food, puts on armour, sleeps at night, and digs itself in when it has no bed. It never kills animals within 100 blocks of a named place, so your farm animals are safe. In a fight it first weighs its health and gear against all monsters around, then fights each kind in its own way, or gets away. It can still die, above all without armour.

## Longer trips

With a key you can ask for more: `multa, get me 20 diamonds`, `get me some resources`, `get yourself iron armor`. It works with an empty bag too: it gets wood and food, makes its tools, and digs its own mine: stairs down and corridors with torches. The mine stays closed: caves on the way are crossed on a walled bridge, water and lava are shut out, the deep dark is avoided. It makes itself iron armor before it goes deep, brings other ores along, and remembers its mines: `go back to the mine` continues where it stopped. If you want, it searches open caves instead, which is quicker and more dangerous. On the way it eats, defends itself, and walls itself in when it is badly hurt. When something happens that needs a decision, for example a full bag, worn tools or an ore you did not ask for, the trip pauses and the model decides with the facts: go on, take it along, go home first, or ask you. It finds the way back along its own tunnel, and continues where it stopped.

## Building

`multa, make an arch here, 9 wide`, `make a sphere of radius 6 out of glass`, `make a small house with a door, windows and a roof`, `copy that house 20 blocks to the east, in oak`. The model draws a plan from named parts; code works out every block, gets the material and the tools (from chests, by crafting or mining), clears the ground, sets up scaffolding of dirt or stone, builds, takes the scaffolding down and compares the result with the plan. On a slope a house gets a foundation; roads and bridges work too, and several multas can build one house together. Sometimes a few blocks of scaffolding stay behind. Plans and copies are remembered and can be changed: `make it two wider`.

## Guarding, trading and places

`multa, guard the house` makes it walk rounds around the place and go for monsters before they are close; hurt, it rests in the middle until it is well. It can do that between other work as well: `farm the sugar cane without stopping, and guard the home`. `multa, find the mending villager` reads the offers of the villagers with a job, enchantments included; it remembers who sells what, goes straight there later, and buys exactly as many as asked. For every named place it keeps a list: chests and traders by themselves, and whatever else the model finds worth noting.

`multa, harvest the sugar cane, craft paper, sell it to the librarian, put the emeralds into the ore chest, and repeat that forever` runs as a list without an end: step by step, without asking the model again. A step with nothing to do is left out for that round, and after another task it goes on at the step where it was. Steps can be daily or for day or night only: `... and once a day chop 64 logs, craft sticks and sell them`. What was done today stays done, also after a restart; a daily step that fails is tried again the same day. The order need not be exact: crafting and selling fetch their material from the known chests, as far as the list itself deals with it, and a sale goes on until the stock or the villager is used up.

In work without an end it looks after itself: with little food left it fetches more from the chests around (or bakes bread from stored wheat), it repairs worn tools and armour at an anvil, and replaces what is gone. It uses no diamonds for new tools. What it cannot find it says once in the chat, and works on.

It shuts every door, trapdoor and gate it has opened, and any fence gate that stands open; doors of others stay as they are. What falls when it breaks or kills something it picks up before it moves on.

## Other mods

It knows the items, recipes, ores and most chests of other mods by their full names, such as `energizedpower:tin_ingot`. Machines without a recipe it knows are used through their window: it sees the slots, what fits into them, and progress and energy if the machine tells them. The terminals and crafting grids of Applied Energistics and Refined Storage work like chests: it looks, takes, puts, crafts in the grid, and can order what the network has a pattern for. Not supported: buttons and fluids of other mods, and drawers without a window.

## What it will not do

- It never breaks a chest or another block that holds something. It never attacks pets, villagers or creatures with a name.
- It does not hit players or other multas by itself. The model is told to be peaceful, but it may decide to, or do it when its own player asks. `/multa set hit-players off` forbids it.
- By itself it breaks nothing within 50 blocks of homes and named places (`/multa place radius <name> <blocks>`), nothing a player placed since the mod was installed, and nothing that looks built. If you ask for exactly that, it does it. `/multa set break-when-asked off` forbids this too.
- A place named mine or quarry is there to be dug: only what people built in it is protected.
- When it has nothing to do, it stays where it is, and goes to bed at night if there is a free one.

## Costs and privacy

- **The model costs money**, paid to its provider with your key. The mod stops at $0.20 a day and $1 a month until you change that with `/multa budget`. The amounts come from the provider's answers. If a provider does not send them, the mod counts $0, so set a limit there as well.
- **What is sent:** messages meant for a multa, player names, positions, and what the multa sees, carries and does go to the address you chose. Other chat is not sent. Nothing goes to the authors of this mod.
- **Keys:** `/multa key` asks whether the key is private (A) or shared with everybody (B), and then for the key itself. Nobody else sees that message, and it is not logged. No key can ever be shown again, only removed: `/multa key remove`, or `/multa key remove shared` for admins and whoever gave it. A private key is only used for the address it was given for; the shared one is removed when the address changes. A message that contains something like a key (`sk-…`) is never shown to anybody.
- **Whoever can open the files of the server can read all keys on it, also the private ones.** This includes the owner of the server and usually the hosting company. No mod can prevent this, because the server itself has to use the key. Only give a key on a server whose owner you trust, make a separate key for it, and set a spending limit at the provider.

## Files

- `config/multa/`: settings, `key` (shared), `keys/` (private) and usage, for all worlds
- `<world>/multa/`: homes, places, notes and known chests of this world, separate for each multa. Sharing a world does not share the key.
- `logs/multa.log`: everything the multas did

## How it works

- **A real player:** the server adds an ordinary player without a network connection and moves it with the game's own physics.
- **Orders:** without a key, fixed patterns turn a sentence into tool calls. With a key, a language model picks the tools. It only says what to do, for example `mine log 20`.
- **Movement:** the mod searches the way over the real blocks (A*), then turns, walks, jumps and swims like a player pressing keys. Eating, hitting back and avoiding creepers are also plain code and need no model.
- **Protection:** one check before every block that is broken. No tool and no model gets around it.
- **Levels:** `/multa level 1` offers whole jobs, `/multa level 5` only bare controls. The higher levels show what a model can do by itself.

| Files in `src/main/java/multa/companion` | What |
|---|---|
| `Multa`, `Body`, `Bell` | one companion: coming and going, home, death, reflexes |
| `Brain`, `Simple` | understanding orders, with and without a model |
| `Tools`, `Works`, `Acts`, `Route` | the tools, whole jobs, single actions, finding the way |
| `Trip`, `Mine`, `Trail` | long trips with pauses for decisions, its own mines, and the known way back |
| `Design`, `Builder`, `Plans` | drawings from parts, building with scaffolding, the building tools |
| `Life`, `Village`, `Social`, `Bond` | its own life, villages, talks among multas, companions and villagers |
| `Survival`, `Combat`, `Night` | food and gear, fighting, sleeping |
| `Sentry`, `Market`, `Spots` | rounds around a place, villagers and their offers, what is where in the named places |
| `Litter`, `Glow` | taking its own steps away again, the small lights |
| `Net` | terminals of Applied Energistics and Refined Storage |
| `Guard`, `Chests`, `Recipes` | what may be broken, what is in the chests, what is made of what |
| `Talk`, `Board`, `Keys`, `Settings`, `Usage` | chat and commands, the board, keys, rules, costs |

## Building

With Java 25: `./gradlew build` (on Windows `gradlew build`) makes the Fabric jar for the version in `gradle.properties`. For another one: `./gradlew build -Pmc=26.4.1 -Ploader=neoforge`. The jars are in `build/libs`.

Nearly all code is shared. `src/fabric` and `src/neoforge` hold what differs between the loaders, `src/mc-…` what differs between the versions of the game, and `versions.properties` lists the versions.

## Licence

[MIT](LICENSE). Not an official Minecraft product; not approved by or associated with Mojang or Microsoft.

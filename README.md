# multa

A companion player for everyone, in solo worlds and on servers: Fabric and NeoForge, Minecraft 26.1.2, 26.2, 26.3 and 26.4.1. New here? [First steps](GUIDE.md)

You bring it with `/multa spawn` and talk to it in the chat:

> **You:** multa, chop 32 logs and put them into the chest at home
>
> **multa-1:** Done, 34 oak logs are in the chest next to the door.

multa is a real player in the world, made by the server itself: no second account, no second game. It understands simple English orders by itself. With a key for a language model you can talk to it freely, and the model decides what to do. The mod does the work: walking, mining, crafting, smelting, sorting chests, farming, building simple shapes, trading, guarding. It gets hungry, needs tools and can die, like everybody else.

## Installing

- Download the jar for your Minecraft version and your loader from the [releases](https://github.com/RyuKaSa/multa/releases/latest), for example `multa-1.5.0+26.3-fabric.jar`.
- Put it (on Fabric also [Fabric API](https://modrinth.com/mod/fabric-api)) into the `mods` folder of your game (solo) or of the server. **Other players need nothing.**
- **A key is optional.** Without one, multa understands simple English orders. With one it understands any sentence and plans longer tasks. The mod is set up for [OpenRouter](https://openrouter.ai). Any address that speaks the OpenAI chat format works, also a free model on your own computer (`/multa url`).

## First steps

1. `/multa spawn` brings your multa, or a Multa Bell: craft it from 5 gold ingots, a stick and an iron nugget, then right-click. Sneak and right-click sends it away.
2. It asks if this is its home. If you say yes, it comes back there after dying, and it protects the place.
3. Write `multa, …` in the chat. If there are several, use the number: `multa-2, come here`.
4. You can talk to it while it works. With a key it keeps working and answers, and only changes its job if you want that. `multa stop` stops it at once. `/multa despawn` sends it away. It comes back where it left, with everything it had.
5. To talk to it freely, type `/multa key`.

## Simple orders, without a key

`chop 20 wood`, `mine 10 iron`, `make a stone pickaxe`, `bring me 5 bread`, `kill 3 zombies`, `guard me`, `follow me`, `come here`, `stay here`, `go home`, `go to 100 64 -20`, `farm`, `farm sugar cane`, `farm sugar cane without stopping`, `plant sugar cane`, `repair the pickaxe`, `fish`, `sort the chests`, `put everything in the chest`, `sleep`, `eat`, `remember this place as farm`. Join them with "and". Near a home or named place it takes trees and stone only if you add "here": `chop 10 wood here`. If it does not understand a part, it does nothing.

`/multa help` lists everything.

## Who may do what

- **Everybody** can have one multa, talk to it, and see usage, status, places and rules.
- **Everybody** can also give a private key. Only their own multa uses it, only they can then give it tasks, and it has its own limit a day (`/multa limit`).
- **Admins** set the shared key, the model, the budget, the places and the rules (`/multa rules`, `/multa set <rule> <value>`). Admins are the host of a solo world or the operators of a server. `/multa admin add <player>` limits this to named players.

## What it will not do

- It never breaks a chest or another block that holds something. It never attacks players, pets, villagers or creatures with a name.
- By itself it breaks nothing near homes and named places, nothing a player placed since the mod was installed, and nothing that looks built. If you ask for exactly that, it does it. `/multa set break-when-asked off` forbids this too.
- When it has nothing to do, it stands still and hits nobody.

## Costs and privacy

- **The model costs money**, paid to its provider with your key. The mod stops at $0.20 a day and $1 a month until you change that with `/multa budget`. The amounts come from the provider's answers. If a provider does not send them, the mod counts $0, so set a limit there as well.
- **What is sent:** messages meant for a multa, player names, positions, and what the multa sees, carries and does go to the address you chose. Other chat is not sent. Nothing goes to the authors of this mod.
- **Keys:** `/multa key` asks whether the key is private (A) or shared with everybody (B), and then for the key itself. Nobody else sees that message, and it is not logged. No key can ever be shown again, only removed: `/multa key remove`, or `/multa key remove shared` for admins and whoever gave it. A private key is only used for the address it was given for; the shared one is removed when the address changes. A message that contains something like a key (`sk-…`) is never shown to anybody.
- **Whoever can open the files of the server can read all keys on it, also the private ones.** This includes the owner of the server and usually the hosting company. No mod can prevent this, because the server itself has to use the key. Only give a key on a server whose owner you trust, make a separate key for it, and set a spending limit at the provider.

## Files

- `config/multa/`: settings, `key` (shared), `keys/` (private) and usage, for all worlds
- `<world>/multa/`: homes, places, notes and known chests of this world. Sharing a world does not share the key.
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
| `Guard`, `Chests`, `Recipes` | what may be broken, what is in the chests, what is made of what |
| `Talk`, `Board`, `Keys`, `Settings`, `Usage` | chat and commands, the board, keys, rules, costs |

## Building

With Java 25: `./gradlew build` (on Windows `gradlew build`) makes the Fabric jar for the version in `gradle.properties`. For another one: `./gradlew build -Pmc=26.4.1 -Ploader=neoforge`. The jars are in `build/libs`.

Nearly all code is shared. `src/fabric` and `src/neoforge` hold what differs between the loaders, `src/mc-…` what differs between the versions of the game, and `versions.properties` lists the versions.

## Licence

[MIT](LICENSE). Not an official Minecraft product; not approved by or associated with Mojang or Microsoft.

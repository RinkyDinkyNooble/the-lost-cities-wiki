# The Lost Cities - DevTool <span style="color:#e03e2d">(Unofficial Companion)</span>

**A companion mod for [The Lost Cities](https://www.curseforge.com/minecraft/mc-mods/the-lost-cities).** <span style="color:#e03e2d"><strong>The Lost Cities is required.</strong></span>

<span style="color:#2dc26b"><strong>Build a pack by building it in Minecraft</strong></span>, open a pack you already have by walking around inside it, and **find the mistake** in the one you are writing.

It adds **no blocks, items, mobs or structures** to your world, and nothing it does changes world generation unless you switch on one of the optional fixes or write its own keys in a pack.

***

## Requirements

Pick the file that matches your loader and your Lost Cities.

<table>
<tr><th align="left">Download</th><th align="left">Loader</th><th align="left">Your Lost Cities</th><th align="left">Java</th></tr>
<tr><td><strong>3.2.0-9.x</strong></td><td>NeoForge 21.11</td><td><a href="https://www.curseforge.com/minecraft/mc-mods/the-lost-cities">The Lost Cities</a> 9.4.0 to 9.5.6</td><td>21 or newer</td></tr>
<tr><td><strong>3.2.0-8.x</strong></td><td>NeoForge 21.0, 21.1</td><td>8.0.0 to 8.4.6</td><td>21 or newer</td></tr>
<tr><td><strong>3.5.0-7.5</strong></td><td>Forge 47+</td><td>7.5.1 to 7.5.6</td><td>17 or newer</td></tr>
<tr><td><strong>3.0.0</strong></td><td>Forge 47+</td><td>7.4.12</td><td>17 or newer</td></tr>
</table>

<table>
<tr><th align="left">Side</th><th align="left">Needed</th></tr>
<tr><td><strong>Server</strong></td><td>Yes. Everything that matters runs there</td></tr>
<tr><td><strong>Client</strong></td><td><span style="color:#3598db"><strong>Optional</strong></span>. Only the Lost Cities menu fixes are client side</td></tr>
</table>

The Lost Cities has no NeoForge release for Minecraft 1.21.2 to 1.21.10, so neither does this.

A mod that rewrites another mod's methods is tied to the shape of those methods, which is why there are several files. Only the 7.4.12 file has stopped being updated: it has none of the fixes since **3.0.0**, two of them for data loss.

<span style="color:#e03e2d"><strong>NOTE</strong></span>: the six sections from "Bring A Building In From A File" to "Turn And Reskin A Building" are in the **3.5.0-7.5** file only. The NeoForge files do not have them yet.

Released under [0BSD](https://opensource.org/license/0bsd).

***

## What It Does

A custom city is a lot of small files, and when one of them is wrong, Lost Cities usually tells you in a way that does not name the file.

*   **Builds a whole pack** out of what you build in game, and opens a pack you already have
*   **Brings a building in from a file**: a schematic, a structure block's file, or plain text
*   **Draws a build** from each side, and as a floor plan of every level
*   **Names the cells somebody changed**, and carries the notes they left on the blocks
*   **Reports what a pack generated**: which buildings, how often, and what failed
*   **Turns, reskins and varies a building** from keys in its own file, so a city stops repeating it
*   **Runs from a server console or a script**, with no game window open
*   **Names the building** that caused a generation error, and where it is
*   **Checks your files as they load** and reports the file and line number
*   **Lets you write comments** and trailing commas in your JSON
*   **Shows which building, part and floor** the generator picked for a chunk
*   **Looks up palette characters and blocks**, in both directions
*   **Carries a pack's licence** with the pack, so credit is not lost in a rebuild
*   **Keeps a broken file from crashing** sphere worlds

***

## Build A Pack By Building It

The workshop is a dimension laid out as a catalogue, with a plot for every shape a pack can hold: 146 rows covering streets, highways, railways, monorails, parks, fountains, bridges, stairs, fronts, rail dungeons, buildings, and every multibuilding footprint up to the 10x10 that fits the default placement area. Widen **multisettings.areasize** and you can have bigger ones: name the footprint with **grow** and a plot appears for it. Each plot sits on chunk boundaries and is floor marked in its own colour. Rows start at eight plots and grow as far as you want.

<table>
<tr><th align="left">Command</th><th align="left">Does</th></tr>
<tr><td><strong>/lcdev workshop build</strong></td><td>Lay the catalogue out</td></tr>
<tr><td><strong>/lcdev workshop go</strong></td><td>Travel there</td></tr>
<tr><td><strong>/lcdev workshop leave</strong></td><td>Go back where you came from</td></tr>
<tr><td><strong>/lcdev workshop here</strong></td><td>What the plot you are standing on compiles into</td></tr>
<tr><td><strong>/lcdev workshop rows</strong></td><td>Every row, each one a place to click</td></tr>
</table>

Build in the plots with whatever you normally build with. Then compile the lot:

**/lcdev export mypack**

That writes a complete datapack and the profile that goes with it, ready to drop into a world. A pack made this way generated a city with **6,112 gold blocks** in it.

**/lcdev export mypack plot** writes just the plot you are standing on, as a fragment with no world style, for sharing one building rather than a city.

***

## Open A Pack You Already Have

Point it at a pack that is loaded and it pastes that pack into the workshop, so you can walk around it and edit it:

**/lcdev import lostcities:standard**

The Lost Cities default pack comes in as **49 assets on 49 plots, 782,080 blocks**, streets included, even though nothing in that pack names a street part. Change one building and compile the whole thing back out.

A building that names several parts for the same level comes in showing all of them rather than the first one repeated. A palette entry's **tag** is carried both ways, so command blocks keep their commands, chests keep their loot tables and spawners keep their mobs. Command blocks arrive unable to fire, because forty spawn commands going off while you are looking at a building is not useful. **/lcdev import mypack:main run** pastes them live instead.

**tagkeys** decides which of a block's NBT reaches the pack, so a chest you opened while building does not ship its contents, and a loot chest does not ship a seed that pins one roll into every copy.

Importing a second city leaves the first one's plots alone, since an import only fills what its own pack needs. It says how many it left behind, and **/lcdev workshop clear** empties the workshop when you want to start again, writing a full backup pack first.

Every plot has a settings file beside your world, with the meaning of each key in a comment above it, so a file you open six months later still says what it does. Edit it in game or in a text editor: values are read from the file every time, so both stay in step without syncing anything.

***

## Bring A Building In From A File

**/lcdev schem place &lt;file&gt;** puts a building on the plot you are standing on. It reads a Sponge schematic (**.schem**), a structure block's **.nbt** and a text building (**.json**). Nothing else has to be installed.

<table>
<tr><th align="left">Question</th><th align="left">Answer</th></tr>
<tr><td><strong>Larger than the plot</strong></td><td>Refused, with the row that fits it</td></tr>
<tr><td><strong>Smaller than the plot</strong></td><td>Centred. <code>corner</code> puts it on the plot's corner</td></tr>
<tr><td><strong>What stood there</strong></td><td>Saved as a schematic, then cleared. <code>keep</code> pastes over it</td></tr>
<tr><td><strong>A block the game does not have</strong></td><td>Refused by name. <code>missing</code> places the rest</td></tr>
<tr><td><strong>Stairs, panes, fences</strong></td><td>Keep the state the file gave them</td></tr>
<tr><td><strong>Chests, spawners, command blocks</strong></td><td>Keep their data. A command block arrives unable to fire</td></tr>
<tr><td><strong>The plot's settings</strong></td><td>Set to the height that was placed</td></tr>
</table>

A building 21 blocks high is four levels and generates with its roof: a townhouse placed this way came out with **every one of its 256 roof slabs**. **/lcdev schem save** writes a plot back out as a schematic.

***

## See A Build Without Flying Round It

**/lcdev look** writes a plot, or any box of the world, as pictures and as text:

<table>
<tr><th align="left">File</th><th align="left">Shows</th></tr>
<tr><td><strong>sheet.png</strong></td><td>The four sides and the top on one image</td></tr>
<tr><td><strong>plans.png</strong></td><td>A floor plan of every level, looking down into it</td></tr>
<tr><td><strong>blocks.json</strong></td><td>Every block as text, with its state and its data</td></tr>
</table>

A slab is drawn as half a square, a stair with its step, a pane edge on as a line. A line marks every chunk edge and every sixth layer, the two places Lost Cities cuts a building. A plan is taken from under a level's ceiling, and a file of your own colours covers blocks whose map colour is nothing like their texture.

***

## See Exactly What Somebody Changed

A touch-up is a dozen cells of a building of thousands. **/lcdev diff** names them.

<table>
<tr><th align="left">Command</th><th align="left">Does</th></tr>
<tr><td><strong>/lcdev diff</strong></td><td>The plot, against how it was last imported or pasted</td></tr>
<tr><td><strong>/lcdev diff tower.schem</strong></td><td>The plot, against a file</td></tr>
<tr><td><strong>/lcdev diff tower.schem x y z</strong></td><td>Any box of any dimension, against a file</td></tr>
</table>

Each cell says what it was, what it is, and which properties differ. A door left open and a chest somebody looked in are marked as use, so they can be told from a change somebody built. A pasted door, chest and command block, untouched, differ in **0 cells**; after four edits, **those four**.

**/lcdev export** writes the same list as **changes.json** beside the pack, so a build that comes back from a review says which cells are new.

**/lcdev note a straight stair here, not a corner** leaves words on the block you are looking at, and they travel with the build.

***

## Ask A Pack What It Generated

**/lcdev verify** reads a square of chunks in a dimension Lost Cities generates and answers with:

*   **How many chunks chose each building**, so the weights can be seen to do what was meant
*   **A copy of each at every height it came in**, with the box to go and look at
*   **Each multibuilding placed whole**
*   **The buildings no chunk chose**, which is how a building no city style names shows up
*   **Each chunk that failed, with the reason**, without reading the log

On a test pack: **408 city chunks, 327 with a building**, and for a part with an undefined character **11 failures, each naming the character and the part**. It took 5 seconds for 289 chunks.

***

## Run It From A Console Or A Script

Every command above works with no player and no game window.

<table>
<tr><th align="left">Command</th><th align="left">Does</th></tr>
<tr><td><strong>/lcdev at building/1x1/0 lcdev schem place tower.schem</strong></td><td>Run a command on a named plot</td></tr>
<tr><td><strong>/lcdev json lcdev export mypack</strong></td><td>Answer as one line of JSON</td></tr>
<tr><td><strong>/lcdev script build.txt</strong></td><td>Run a file of commands</td></tr>
</table>

A JSON answer carries the result, the numbers, and for each refusal what was refused and what to change.

**lcdev.py**, a single file in the [wiki repository](https://github.com/RinkyDinkyNooble/the-lost-cities-wiki/tree/main/agent), drives a server from a shell: start it, run commands, install an exported pack, restart, and report what generated. So a pack can be built, exported, generated and checked by a script, on a machine with nothing but a server on it.

***

## Turn And Reskin A Building

One building file covers every turn and every colourway, in a city and where it is <span style="color:#3598db"><strong>scattered</strong></span> outside one. The keys go in your pack's own files. A pack that uses them still loads without DevTool, with every building as you wrote it.

<table>
<tr><th align="left">Key</th><th align="left">Does</th></tr>
<tr><td><strong>rotations</strong></td><td>Each placed copy takes one of the turns you list. Every block turns with it, modded ones and command blocks too</td></tr>
<tr><td><strong>skins</strong></td><td>Each copy wears one look: a palette, a block for block map, or both</td></tr>
<tr><td><strong>connections</strong></td><td>Panes, fences, walls and stairs keep the shape you wrote, or join the building next door</td></tr>
<tr><td><strong>skinrules</strong></td><td>A city style swaps blocks for chosen buildings, floors or biomes</td></tr>
<tr><td><strong>selection</strong></td><td>No two side by side buildings the same. Measured: <span style="color:#2dc26b"><strong>0 pairs of 83</strong></span>, against 14 of 95 without it</td></tr>
</table>

The first three work on scattered buildings too, and a scattered file can set its own. One that stands beside a highway keeps facing the road.

***

## A Pack's Licence Travels With The Pack

Import a pack and DevTool shows what its author said about reuse, reading **license.txt** from the pack itself. Export, and those statements are carried into what you build, one heading per namespace, so a pack compiled out of somebody else's content does not ship with the credit stripped out.

A namespace that states nothing is reported as **nothing found**, which is not the same as nothing being reserved. Copyright is automatic, so the mod says so rather than guessing on the author's behalf.

***

## Find Out What Actually Went Wrong

One broken building makes Lost Cities produce errors from every chunk that asked about it, and none of them say which building it was. DevTool says it directly:

<pre>
<span style="color:#e03e2d">Misconfiguration!</span> Floor were generated for a building where no part condition matches!
  <span style="color:#7f7f7f">[building mypack:tower at chunk 10,8, levels 0 to 6 inclusive.
   Every chunk that queries this one fails the same way]</span>
</pre>

On a test pack with three broken buildings, 78 similar looking failures became **three named ones**. Missing palette characters are reported the same way, with the character's code and name when it cannot be printed.

***

## Your Files Are Checked As They Load

<pre>
Lost Cities asset check: <span style="color:#e03e2d">2 errors</span>, <span style="color:#e67e23">1 warning</span>
  <span style="color:#e03e2d">ERROR</span>  mypack:lostcities/buildings/tower.json:10  levels [3] match no part
         <span style="color:#7f7f7f">Levels run -0 to 3 INCLUSIVE, so 'maxfloors': 3 is a 4-storey building</span>
  <span style="color:#e03e2d">ERROR</span>  mypack:lostcities/palettes/test.json:72  'loot': "minecraft:chests/simple_dungeon"
         <span style="color:#7f7f7f">looks like an ID, but 'loot' names a Condition</span>
  <span style="color:#e67e23">WARN</span>   mypack:lostcities/buildings/tower.json:13  range "0,2,9" has more than two numbers
         <span style="color:#7f7f7f">The mod reads the first two and discards the rest, silently</span>
</pre>

It catches floor ranges that leave a level with nothing to build, conditions that can never match, invalid block names, weighted lists that do not add up, layers that are the wrong size, Condition entries whose weight is negative, adds up to nothing or cannot be read, and two faults that otherwise pass in silence on 1.20.1: a monorail part written as a list, which Lost Cities swaps for its own default part, and an inline palette written as a bare list, which loads perfectly and generates an empty building.

<span style="color:#2dc26b"><strong>The check never blocks anything.</strong></span> It tells you what is wrong and lets the pack run.

On Minecraft 1.21 and newer, Minecraft itself is stricter. A field of the wrong type, like that monorail list, stops the server at startup, with the file named. Edit one of those while the game is running and **/reload** warns you before you restart into it.

***

## Ask Why A Chunk Generated The Way It Did

<table>
<tr><th align="left">Command</th><th align="left">Does</th></tr>
<tr><td><strong>/lcdev report</strong></td><td>Profile, world style, city style, building, and the part on each level</td></tr>
<tr><td><strong>/lcdev key name</strong></td><td>What a profile key means, its section, type, range and default</td></tr>
<tr><td><strong>/lcdev char G</strong></td><td>What a palette character resolves to here</td></tr>
<tr><td><strong>/lcdev block minecraft:gold_block</strong></td><td>Which characters produce that block here</td></tr>
<tr><td><strong>/lcdev in mypack:mystyle char G</strong></td><td>The same lookup inside one named asset</td></tr>
<tr><td><strong>/lcdev conditions</strong></td><td>Every Condition loaded</td></tr>
<tr><td><strong>/lcdev condition chestloot</strong></td><td>Its entries, each one's share, and the test that places it</td></tr>
</table>

**in** inspects a named file without needing a generated city to stand in first, so a condition can be tested rather than waited on.

**condition** is worth knowing about. In a palette, **loot** and **mob** name a Condition, not a loot table or an entity, and this shows what one holds without opening the pack file by hand.

Tab completion does not read every loaded file on every keystroke. On a server holding 911 Lost Cities assets that cost **99 ms a character**, close to two seconds to type one name; it is **0.1 ms** now.

***

## Palettes As Large As Your Build

Every distinct block state in a pack needs its own palette character. The pool the exporter draws from holds about **40,000** of them, against the roughly 26,000 block states Minecraft ships, so a detailed build does not run out.

Characters are chosen to survive being written to a file and read back: nothing blank, nothing that reorders the text around it, nothing a normaliser would rewrite, and nothing above **U+FFFF**, which Lost Cities would read as two cells and shift the rest of the row.

***

## Comments In Your Files

JSON does not allow comments. DevTool does:

Put two slashes and a note after any entry, or on a line of its own: **// used on every level**.

Trailing commas work too. Files can be named **.json** or **.json5**, and where both exist the **.json5** one wins. This applies to your datapacks and to your Lost Cities profiles.

***

## Where It Goes, And Where Your Files Can Live

Your Lost Cities files can stay where you already keep them: the world's **datapacks** folder, a global datapack loader, or **kubejs/data**.

Everything that matters runs on the server. The workshop, export and import, reading **.json5**, the load-time check, the better error messages and every **/lcdev** command all live there. Only the Lost Cities menu fixes are client side, so a client install is optional and a client without the mod can still join a server that has it. In single player, one install covers both.

<span style="color:#e03e2d"><strong>The machine loading the pack does need it.</strong></span> Without DevTool, Lost Cities cannot read a **.json5** file at all, and a **.json** file with comments or trailing commas fails to load.

Every **/lcdev** command needs permission level 2, which means **op** on a server and cheats enabled in single player. It teleports between dimensions, writes tens of thousands of blocks and writes files beside your world, so it is a tool for building a pack rather than a feature for players.

***

## Optional Fixes

Two fixes correct bugs in Lost Cities itself. Both are **off by default**, because turning one on changes what a seed generates, and each is switched separately in **config/lostcities_devtool-common.toml**.

*   **belowpart**: a condition that checks the part below it, as its name says
*   **streetblocks.parts.full**: an option that can actually be selected. Measured on the same pack and seed: the **full** shape draws **nothing** with the fix off and **760 blocks** with it on

On older Lost Cities there can be nothing to fix: the **full** street fix does nothing before 8.3.0, and the **belowpart** fix does nothing before 8.2.6. The log says so at startup.

Three more are on by default and touch only the Lost Cities menus, so they cannot change a world. Pressing Customize after having played a world no longer crashes the game. Right-clicking the profile button walks back through the list, so overshooting the profile you wanted no longer means cycling all the way around. The Cities button stays where it is when you resize the window.

***

## Sphere Worlds Do Not Crash On A Broken File

Some Lost Cities world types take the server down when a chunk fails to generate. Measured on the same pack and seed: <span style="color:#e03e2d"><strong>21 crashes</strong></span> before, <span style="color:#2dc26b"><strong>none</strong></span> after, with all 338 errors logged instead. The broken chunk still fails, and nothing about the fault is hidden or changed. This is on by default, can be turned off, and covers **spheres**, **cavernspheres** and **space**.

***

## Try It Before You Write Anything

Three example datapacks are [in the wiki repository](https://github.com/RinkyDinkyNooble/the-lost-cities-wiki/tree/main/docs/examples/json5-test). They build the same small city three different ways, so you can see how the files fit together before starting your own.

Every command, argument and flag is written up in [The DevTool Commands](https://rinkydinkynooble.github.io/the-lost-cities-wiki/tooling/lcdev/) and [Building From a Console or a Script](https://rinkydinkynooble.github.io/the-lost-cities-wiki/tooling/scripting/), and the rest of the [Lost Cities Wiki](https://rinkydinkynooble.github.io/the-lost-cities-wiki/) covers the format itself with examples.

***

## Credit

The Lost Cities is created by **McJty**. The Lost Cities Discord answered questions that no documentation covered.

DevTool is an **unofficial companion mod** and is **not affiliated with or endorsed by McJty or The Lost Cities.**

Released under [0BSD](https://opensource.org/license/0bsd).

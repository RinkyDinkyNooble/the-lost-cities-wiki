# 3.5.0-7.5

For The Lost Cities 7.5.1 to 7.5.6, on Minecraft 1.20.1 and Forge 47+.

Turns, skins and connected blocks now reach <span style="color:#2dc26b"><strong>scattered buildings</strong></span>, the ones Lost Cities stands outside its cities. One building file is enough for a city and for the countryside, with no turned copies.

<table>
<tr><th align="left">Download</th><th align="left">Your game</th><th align="left">Your Lost Cities</th></tr>
<tr><td><strong>3.2.0-9.x</strong></td><td>1.21.11, NeoForge</td><td>9.4.0 to 9.5.6</td></tr>
<tr><td><strong>3.2.0-8.x</strong></td><td>1.21 or 1.21.1, NeoForge</td><td>8.0.0 to 8.4.6</td></tr>
<tr><td><strong>3.5.0-7.5</strong></td><td>1.20.1, Forge</td><td>7.5.1 to 7.5.6</td></tr>
<tr><td><strong>3.0.0</strong></td><td>1.20.1, Forge</td><td>7.4.12</td></tr>
</table>

## Scattered Buildings

*   **rotations**, **skins** and **connections** on a building or a multibuilding also apply where a scattered file places it.
*   A scattered file can set the same three keys itself, and they win over the building's. An empty list, or a rotations list holding only 0, switches the building's off there.
*   The columns Lost Cities repeats under a building on a slope turn with it and take its skin.
*   A building beside a highway <span style="color:#3598db"><strong>keeps facing its road</strong></span>. It can wear a skin, and never takes a random turn.

## If Your Pack Already Uses These Keys

<table>
<tr><th align="left">Your pack has</th><th align="left">New chunks show</th></tr>
<tr><td>A building with <strong>rotations</strong> or <strong>skins</strong> that is also scattered</td><td>It turned or reskinned there too. Put an empty list on the scattered file to keep it as it was</td></tr>
<tr><td>A turned multibuilding that is not square, scattered</td><td>It can stand elsewhere in its area, since the ground is tested for its turned size</td></tr>
<tr><td>A scattered building with <strong>rotatable</strong> beside a highway, and any of these keys</td><td>Every block turned to face the road, and not only its stairs and doors</td></tr>
</table>

A pack with none of these keys generates as it did. Chunks already generated do not change.

## Also

*   **/lcdev look** over a scattered building names its file, its building, its turn and its skin.
*   New load checks: a skin naming a palette no pack has, a key that does nothing on a scattered file, and rotations on a file that only ever stands beside a highway.
*   Turned and skinned buildings are laid faster.

## Fixed

*   In a pack loaded through KubeJS, once in a while the load check called a good file unreadable, or <span style="color:#e03e2d"><strong>a building's turns and skins were left out</strong></span> until the next reload. Each file is now read by one reader at a time, and asked for again if a read fails.
*   A skin naming a palette that does not exist lost the whole chunk. It is now laid without that palette, and the load check names it.
*   A multibuilding file whose own name ends in .r90, .r180 or .r270 could not be placed. It now can, where the pack has no file of the same name without the ending.
*   With **variants = false**, such a file could be replaced by a turned copy of another.

## Supported Range

Unchanged: 7.5.1 to 7.5.6. Built and tested on 7.5.6.

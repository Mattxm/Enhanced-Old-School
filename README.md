# Enhanced Old School

Enhanced Old School is a RuneLite renderer plugin with configurable visual effects and world rendering options. On first use in each profile, it imports compatible renderer settings and existing Enhanced Old School settings from the legacy GPU settings group. The two renderers then store settings independently. RuneLite disables conflicting renderers while this plugin is active.

This beta is intended for testing across different areas and hardware. Reports of visual issues or performance changes are welcome, especially when they include the location, relevant settings, and a screenshot.

## Features

- **World and sky:** Add an outdoor sky gradient, set default sky colors, and edit area-specific colors in the sidebar. Enable **Use Custom Skybox Colors** to apply saved area colors. **Hide unrelated maps** limits visible map areas to the loaded location. **Gap filler (experimental)** fills some gaps around loaded terrain and objects that expose the underside of the map.
- **Fog:** Fade distant scene geometry and blend the scene edge toward the active sky color. Fog depth, opacity, and sky edge fade are adjustable independently.
- **Terrain and textures:** Smooth compatible neighboring land or water tile colors, adjust smoothing strength, lift deep shading on untextured terrain, and blend between standard and brighter texture lighting.
- **Water:** Gentle surface ripples stay small in narrow rivers and broaden offshore. Adjust **Water motion speed** to slow, speed up, or pause them, or turn off **Waves** to hide them. **Shoreline** tints the shallow bands near land, while **Waterline** draws the thin pale edge at the bank. Appearance and opacity are adjustable.
- **Lava:** Adjust animated lava, crust, bubbles, brightness, and shadows.
- **Ambient occlusion:** Add contact shading and choose which object types contribute to the effect.
- **Rim lighting:** Add a depth-based highlight to scenery, terrain, players, and NPCs.
- **Roofs:** Reveal roofs by entry and hover, proximity, or both. Configure reveal distance, timing, easing, and dither size.

## Using the sky color editor

Enable **Show sky color editor** in the **World** section to add the editor to the RuneLite sidebar. It lists overworld and cave areas separately. Select an area to preview its color in the current scene; double-click it or press **Edit** to change it. Enable **Use Custom Skybox Colors** to use saved area colors. The **Overworld sky color** and **Cave sky color** settings provide fallback colors for locations without an area-specific color.

## Settings

Use the switches in each section to enable or disable optional effects. The General section contains draw distance, anti-aliasing, UI scaling, and FPS controls.

Surface opacity controls how much of submerged scenery shows through water. Shoreline controls the shallow-water tint, while Waterline controls the pale edge along banks. Separate switches control waterlines around scenery and around players and NPCs.

## Development

On Windows, run `./gradlew.bat run` from the project directory to launch the development client. This uses a separate RuneLite profile so development settings stay isolated from your regular client profile. Use `./gradlew.bat -PdevTools=true run` to expose the Debug section and settings marked **[D]**. In that build, the sky editor also has **Save as defaults** and **Reset regions** controls. Saving requires confirmation and the project folder and updates only the bundled region polygons and their colors. Reset regions clears only profile overrides for those polygons and colors. Sign in to the development client using RuneLite's [Jagex Accounts instructions](https://github.com/runelite/runelite/wiki/Using-Jagex-Accounts).

The developer build includes renderer timing logs and water profiling variants. Enable **Log renderer performance** and use **Water profile variant** to compare individual effects in a stationary view. **GPU comparison mode** disables enhanced effects for an internal baseline using this plugin's renderer.

For checkouts under OneDrive, Gradle writes generated files to a checkout-specific directory under `%LOCALAPPDATA%\RuneLiteGraphicsModBuild`.

## Data and licenses

The bundled area catalog is adapted from [117HD's area data at commit 828a758](https://github.com/117HD/RLHD/blob/828a758e2f3bf16fcb73b8e4d7e62f8451004288/src/main/resources/rs117/hd/scene/areas.json). It supplies map coordinates used by **Hide unrelated maps** and some sky-area checks. The sky regions and colors are defined in this project. The catalog's BSD 2-Clause license and attribution are included in `src/main/resources/com/runelitegraphicsmod/area-catalog-LICENSE.txt`.

This project is distributed under the BSD 2-Clause License; see [LICENSE](LICENSE). A copy is also bundled in the plugin JAR as `META-INF/LICENSE-Enhanced-Old-School.txt`. Third-party source files and resources retain their respective license notices.

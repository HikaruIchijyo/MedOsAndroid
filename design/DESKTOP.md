# Desktop / tablet layout spec (for the implementing agent)

**Implemented** in `shared/src/commonMain/kotlin/com/medos/mobile/ui/desktop/` (`DesktopApp.kt` shell, `DesktopScreens.kt` screens)
and switched on automatically by `MedApp.kt` when the window is >= 840dp wide (Android tablets, foldables,
ChromeOS, split-screen). Open `design/desktop-preview.html` in a browser for the interactive visual reference.

What is implemented: shell, sidebar (icons/labels), top tabs, contextual dock, drawer, settings,
live eGFR calculator (CKD-EPI 2021), reader with text size + bookmark. The listed screens are the
same `commonMain` screens the phone uses; no placeholder/`TODO(agent)` markers remain in the code.
Ctrl+K opens search (needs keyboard focus on the root; on Android needs a hardware keyboard).

The Compose Multiplatform migration is done: `shared`, `androidApp`, `desktopApp`.

## Adaptive shell (one codebase)
Use window width classes (`currentWindowAdaptiveInfo()` or `BoxWithConstraints`).

| Width | Shell |
|---|---|
| < 600dp (phone) | Current app: floating bottom bar + bottom sheets + drill-down settings |
| >= 840dp (desktop / tablet landscape) | Floating icon sidebar + floating top tab bar + contextual bottom dock |
| 600-840dp | Phone shell with 2-column card grids (optional) |

## Desktop shell
Window background = canvas (darker than surface). Two rounded surfaces (22dp) inset 10dp:
1. **Sidebar** (56dp icon-only, 168dp with labels; user setting). Items: Home, Clinical, Q-Bank, Library, Diseases, Glossary | Calculators, Drugs, ACLS | spacer | Modules, Logs, Settings. Selected = primaryContainer pill. Icon-only shows a label tooltip on hover. All features are visible, so there is no "More".
2. **Content surface** with floating overlays:
   - **Top bar** (pill, top-center, 12dp from top): open-topic tabs (closable, `+` button) + `Ctrl K` search button. Opens a command palette.
   - **Bottom dock** (pill, bottom-center, 14dp): contextual per screen.
     Home: Resume, Dosing, Calculators, Emergency. Reader: text size -/+, bookmark, highlight, note, share, outline. Calculator: reset, copy result, history, units. Hidden on Settings.
   - Page content reserves ~64dp top and ~76dp bottom padding so overlays never cover it.
3. **Modules / Logs** = right drawer (310dp, floating, rounded, light scrim), NOT a bottom sheet and NOT docked (docking squeezes content).

## Screen layouts (desktop)
- Home: centered column, max width 560dp. Flat rows in one card per group (no card per row).
- Clinical: topic list (200dp) | reader (max-width text, 1.6 line height).
- Calculators: grouped list (200dp) | form (3 inputs per row) + large result card.
- Settings: categories left | one grouped card per section on the right. Settings holds "Sidebar: Icons/Labels", "Top tab bar", "Bottom dock" toggles.
- Rule: on desktop use flat rows with hairline dividers inside a single card; keep per-row cards for phone only.

## Tokens (same as phone, see ui/theme/Theme.kt)
Add: `canvas` (Dark #080B0D, Black #000, Light #E4EAEC); content surface = `background`; floating bars use `surfaceContainerHigh` + 1dp outlineVariant + soft shadow (0 8 24 / 30% black).

## Compose Multiplatform migration
1. Create modules: `shared` (all current code), `androidApp`, `iosApp`, `desktopApp`.
2. Swap deps to JetBrains versions: compose, material3, navigation-compose (`org.jetbrains.androidx.navigation`), lifecycle-viewmodel, datastore-preferences (KMP), `compose.materialIconsExtended`.
3. Android-only code behind `expect/actual`: haptics (`HapticFeedback`), status/navigation bar appearance (`MedTheme` SideEffect), `enableEdgeToEdge`, DataStore file path.
4. Add `AdaptiveShell` that picks phone vs desktop shell; screens stay shared.
5. Desktop extras: hover states, keyboard shortcuts (Ctrl+K, G then letter), resizable panes, drag-to-reorder pinned tabs (replace the up/down arrows).

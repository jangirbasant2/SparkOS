# Spark Pixel Art & Free-Mix Guide (`PIXEL_ART_GUIDE.md`)

Use this guide when creating custom sprites in external pixel-art tools (Aseprite, LibreSprite, Pixilart, Piskel) or using the built-in **Pixel Face Studio** (`Settings -> Open Studio` / `Free-Mix Composer`) and **Faces & Trigger Guide**.

---

## 1. Canvas Geometry (16:9 Landscape Virtual Grid)

DeskBot renders its companion face at **64 × 36 virtual pixels** on pure OLED `#000000`, scaled uniformly with sharp integer pixel sizing. By default (`Follow Face on Screen = OFF`), the face remains anchored strictly dead-center `(0, 0)` ready for physical pan-tilt servo heads while background vision offsets (`offsetX`, `offsetY`) continue running.

| Layer / Region | Size (px) | Top-Left Anchor on 64×36 Grid | Notes |
| :--- | :---: | :---: | :--- |
| Full Face Grid | `64 × 36` | `(0, 0)` | Landscape 16:9 canvas (center-locked by default) |
| Left Eye Stamp | `16 × 16` | `(10, 5)` | Optional `±3px X / ±2px Y` shift when Follow Face is ON |
| Right Eye Stamp | `16 × 16` | `(38, 5)` | Optional `±3px X / ±2px Y` shift when Follow Face is ON |
| Mouth Stamp | `16 × 16` | `(24, 20)` | Active lip shapes usually sit inside rows `3..11` |
| Cheek Blush Left / Right | `5 × 2` | `(6, 19)` / `(53, 19)` | Rendered automatically on `HAPPY`, `GESTURE_HEART`, `SHY_BLUSH` |
| Corner Status Icons | `3..7 px` | `(55..61, 2..7)` | `?`, `!`, sparkles, floating `Zzz`, low-battery `[| ]`, charging `⚡` |
| Voice Equalizer Bar | `24 × 2` | `(20, 34..35)` | Active along bottom edge when `LISTENING` |

---

## 2. Color Keys & PNG Mapping

| Key Index | Role | Default Neon Lime | PNG Import Rule (`bitmapToStamp16x16`) |
| :---: | :--- | :--- | :--- |
| `0` | Background / Off LED | `#000000` (transparent) | Alpha `< 64` OR luminance `< 24` |
| `1` | Primary Face LED | Palette Primary (`#B8FF00`) | Any other opaque lit pixel |
| `2` | White Catchlight / Highlight | Palette Secondary (`#FFFFFF`) | Near-white (`R > 225, G > 225, B > 225`) |
| `3` | Accent / Blush / Tongue | Palette Blush/Accent (`#FF5F7E`) | Warm red/pink/orange (`R > G + 60` & `R > B + 40`) |
| `4` | Pupil Iris Anchor *(code only)* | Cutout iris inside eye | Centered when `followFaceOnScreen == false` |
| `5` | Dark Shaded Lens *(code only)* | `#1A241A` lens tint | Used inside `COOL` sunglasses frame |

---

## 3. External Sprite Pack Folder & File Names

Place crisp nearest-neighbor `16 × 16` RGBA PNGs in `/data/data/com.deskbot.app/files/pixel_packs/` or `app/src/main/assets/pixel_packs/`:
- `left_eye.png` *(required to trigger import)*
- `right_eye.png` *(optional — automatically mirrors `left_eye.png`)*
- `mouth.png` *(optional — retains current mouth)*

---

## 4. Complete Expression Catalog (Priority Order & Trigger Summary)

| Face ID | Category | Priority | Eyes / Overlay | Exact Trigger |
| :--- | :--- | :---: | :--- | :--- |
| `SHOT_LEFT_EYE` | GESTURE | `P0` | Screen-left `X`/sparks, right eye looks left, zigzag mouth | LEFT-hand finger gun upward recoil / `"bang!"` (`4.2s` + `1.5s GRUMPY`) |
| `SHOT_RIGHT_EYE` | GESTURE | `P0` | Screen-right `X`/sparks, left eye looks right, zigzag mouth | RIGHT-hand finger gun upward recoil / `"bang!"` (`4.2s` + `1.5s GRUMPY`) |
| `SHOT_BOTH_EYES` | GESTURE | `P0` | Both `X X` + crackling sparks + zigzag mouth | Dual finger gun recoil within `250ms` (`4.2s` + `1.5s GRUMPY`) |
| `GLITCH_ERROR` | SYSTEM | `P1` | Alternating `@ @` & glitch bars | Gemini Live WebSocket error / disconnect (`2.5s`) |
| `CHARGING` | SYSTEM | `P1` | Bright eyes + `⚡` bolt | USB / Type-C power cable plugged in (`4.0s`) |
| `NERVOUS_AIM` | GESTURE | `P2` | Wide eyes + animated forehead sweat-drop | Hold finger-gun aim pose `> 250ms` |
| `SPEAKING` | VOICE | `P2` | Active face + 5 RMS mouth buckets | Assistant speaking 24 kHz TTS audio |
| `GESTURE_HEART` | GESTURE | `P3` | Pixel heart eyes + blush | Two-hand `HEART` gesture |
| `STARSTRUCK` | SOCIAL | `P3` | 5-point glowing star eyes + wide grin | `PEACE` gesture or reunion after `> 15 min` away (`4.0s`) |
| `WINK` | GESTURE | `P3` | Open left eye + `<` winking right eye | `OK` hand gesture or friendly proactive check-in (`3.0s`) |
| `GESTURE_THUMBS_UP` | GESTURE | `P3` | Happy eye + wink + sparkle | `THUMBS UP` hand gesture |
| `GRUMPY` | SOCIAL | `P3` | Angled `\ /` furrowed brows + stern mouth | `THUMBS DOWN` gesture or `MOCK_ANNOYED` pop-in |
| `GESTURE_CROSS` | GESTURE | `P3` | `X X` eyes + small `o` | Two-hand `CROSS` gesture |
| `CURIOUS` | GESTURE | `P3` | Raised left brow + tilted `o` + `?` spark | Unknown gesture held steady 1.5s or asking user |
| `SHY_BLUSH` | GESTURE | `P4` | Happy curved eyes + strong cheek blush | Follows `GESTURE_HEART` for `2.5s` (or voice `"shy"`) |
| `COOL` | SYSTEM | `P5` | Pixelated sunglasses + diagonal white glint | Local phone action completed or gesture learned (`3.0s`) |
| `SURPRISED` | SOCIAL | `P6` | Wide eyes + `o` + `!` spark | 400ms startle jump on sudden pop-in or user `SURPRISED` |
| `PLAYFUL` | SOCIAL | `P6` | Narrow open + cheeky smirk | Sudden pop-in `PLAYFULLY_STARTLED` mood |
| `SLEEPING_AWAY` | SOCIAL | `P6` | Relaxed closed `U` arcs + rising `Zzz` | Out of camera view `>= 20 seconds` |
| `DROWSY` | EMOTION | `P6` | Half-lidded tired eyes + periodic yawn | User `DROWSY`, `10–20s` away wind-down, or after `11:30 PM` idle |
| `HAPPY` | EMOTION | `P7` | Curved `^ ^` eyes + bright smile + blush | Sustained user `HAPPY` or joyful reunion |
| `EMPATHETIC` | EMOTION | `P7` | Soft calm tilted eyes | Sustained user `ANGRY` or `SAD` |
| `FOCUSED` | VOICE | `P7` | Narrowed visor focus eyes | Sustained user `FOCUSED` or Live connecting |
| `LOW_BATTERY` | SYSTEM | `P8` | Dimmed droopy eyes + blinking battery `[| ]` | Phone battery `<= 20%` and unplugged |
| `LISTENING` | VOICE | `P9` | Wider attentive eyes + bottom mic equalizer | Live Voice `LISTENING` state |
| `NEUTRAL` | VOICE | `P10` | Rounded LED eyes + calm smile | Default dead-center idle face |

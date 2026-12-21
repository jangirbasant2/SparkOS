# DeskBot Pixel Art Creation Guide (`PIXEL_ART_GUIDE.md`)

Use this guide when creating custom sprites in external pixel-art tools (Aseprite, LibreSprite, Pixilart, Piskel) or using the built-in **Pixel Face Studio** (`Settings -> Customize Pixel Face`).

---

## 1. Canvas Geometry (16:9 Landscape Virtual Grid)

DeskBot renders its companion face at **64 × 36 virtual pixels** on a pure OLED `#000000` background, scaled uniformly with sharp integer pixel sizing:

| Layer / Region | Size (px) | Top-Left Anchor on 64×36 Grid | Notes |
| :--- | :---: | :---: | :--- |
| Full Face Grid | `64 × 36` | `(0, 0)` | Landscape 16:9 canvas |
| Left Eye Stamp | `16 × 16` | `(10, 5)` | Shifts `±3px X`, `±2px Y` with live user gaze |
| Right Eye Stamp | `16 × 16` | `(38, 5)` | Shifts `±3px X`, `±2px Y` with live user gaze |
| Mouth Stamp | `16 × 16` | `(24, 20)` | Active lip shapes usually sit inside rows `3..11` |
| Cheek Blush Left / Right | `4 × 2` | `(7, 19)` / `(53, 19)` | Rendered automatically on `HAPPY` & `HEART` |
| Sparkle / `!` / `Zzz` Effects | `3..5 px` | `(57, 2..6)` or `(5, 6)` | Corner badges above/beside eyes |
| Voice Equalizer Bar | `24 × 2` | `(20, 34..35)` | Active along bottom edge when `LISTENING` |

---

## 2. Color Keys & PNG Mapping

When painting inside Pixel Studio or importing `16×16` PNG stamps from `pixel_packs/`:

| Key Index | Role | Default Neon Lime | PNG Import Rule (`bitmapToStamp16x16`) |
| :---: | :--- | :--- | :--- |
| `0` | Background / Off LED | `#000000` (transparent) | Alpha `< 64` OR luminance `< 24` |
| `1` | Primary Face LED | Palette Primary (`#B8FF00`) | Any other opaque lit pixel |
| `2` | White Catchlight / Highlight | Palette Secondary (`#FFFFFF`) | Near-white (`R > 225, G > 225, B > 225`) |
| `3` | Accent / Blush / Tongue | Palette Blush/Accent (`#FF5F7E`) | Warm red/pink/orange (`R > G + 60` & `R > B + 40`) |
| `4` | Dynamic Pupil Cutout *(code only)* | Cutout iris shifts inside eye | Internal engine slot for gaze-tracked iris cutout |

---

## 3. External Sprite Pack Folder & File Names

To test or distribute external `16×16` PNG packs on-device (supported by `JsonCustomPixelPackRepository.tryImportExternalPngPack()`):

1. Place PNGs in either:
   - App internal files: `/data/data/com.deskbot.app/files/pixel_packs/`
   - Or bundled assets: `app/src/main/assets/pixel_packs/`
2. Required filenames (nearest-neighbor crisp `16 × 16` RGBA PNGs):
   - `left_eye.png` *(required to trigger pack import)*
   - `right_eye.png` *(optional — automatically mirrors `left_eye.png` if omitted)*
   - `mouth.png` *(optional — keeps current mouth if omitted)*

---

## 4. Complete Expression & Mouth Animation Frame List

| State / Event | Eyes Shown | Mouth / Overlay | When Triggered |
| :--- | :--- | :--- | :--- |
| `IDLE` | Rounded LED block + moving iris | Subtle closed smile | Default calm presence or custom pack active |
| `HAPPY` | Curved `^ ^` eyes | Wide smile + blush + sparkles | User is `HAPPY` or playful mood |
| `EMPATHETIC` | Soft tilted warm eyes | Gentle reassuring line | Calming `ANGRY` or comforting `SAD` user |
| `SURPRISED` | Tall wide eyes | Small `o` mouth + `!` spark | Sudden pop-in (`400ms` jump) or user `SURPRISED` |
| `PLAYFUL` | Narrow open + cheeky `<` wink | Smirk | Playful / mock-annoyed sudden pop-in |
| `FOCUSED` | Narrowed visor eyes | Flat focus line | Tool calls, Voice connecting, or user `FOCUSED` |
| `LISTENING` | Wider attentive eyes | Idle/custom + bottom equalizer | Live Voice `LISTENING` synced to mic RMS |
| `SLEEPY` | Closed relaxed U-arcs | Flat line + rising `Zzz` | Away from camera `>= 20s` or user `DROWSY` |
| `GESTURE_HEART` | Pixel hearts in both eyes | Wide smile + blush | User shows 2-hand `HEART` gesture |
| `GESTURE_SPARKLE` | Cheerful wink | Happy smile + sparkles | User shows `THUMBS UP`, `OK`, or `PEACE` |
| `GESTURE_CROSS` | `X X` eyes | Small `o` | User shows `CROSS` gesture |

**Voice Lip-Sync Buckets (`VOICE == SPEAKING`, 24 kHz PCM RMS):**
- `CLOSED` (`rms < 0.04`)
- `SMALL_OVAL` (`0.04 <= rms < 0.14`)
- `MEDIUM_OPEN` (`0.14 <= rms < 0.28`) — swaps to `HAPPY_TALK` during cheerful/heart/sparkle moods
- `WIDE_OPEN` (`rms >= 0.28`)

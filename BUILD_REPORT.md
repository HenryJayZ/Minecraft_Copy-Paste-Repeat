# Build Report — Horizon 26.3 `copy_paste_repeat` 1.0.0

- **Pinned build:** Horizon `c666da0ce8ba97d5542e9d321d40f9df10455e29` (Minecraft 26.3, Nightly 2026-12-20)
- **Mode:** sandboxed WebAssembly `.hmod` (`kind = "mod"`, `side = "both"`)
- **Pinned WASM toolchain:** Rust `1.99.1 (58cf8f9c3 2026-10-13)`
- **Bundle SHA-512 (from `horizon-mod.toml [wasm]`):** `7474920be16ae6a3f0802022f1ea29a64d90fa4cff917535301223c433d4b9290159927269d11555474a774e0a8123b1dd2dbf40f12b8b5d97d8511b1587f583`
- **Final artifact:** `dist/copy_paste_repeat.hmod` (also produced at `target/horizon-mod/copy_paste_repeat.hmod`)
- **Final artifact size:** `3,875,804` bytes
- **Final artifact SHA-256:** `310f3b9757d7145951e4aa280bba94b92d10c7c95237cc778c46c4c452a836c5`
- **Contents:** 21 files — `horizon-mod.toml` (with `[wasm]`), `mod.wasm` (16,987,112 bytes), `Cargo.toml`, `Cargo.lock`, `LICENSE`, `README.md`, `icon.png`, `uses.json`, `src/{lib,model,config}.rs`, 3 item models + 3 16×16 RGBA PNGs + item definition + lang, 1 item declaration JSON, 1 shaped recipe JSON.

## Verification output

```text
$ cargo test
running 19 tests
test result: ok. 19 passed; 0 failed; 0 ignored; 0 measured; 0 filtered out; finished in 0.00s

$ cargo clippy --all-targets -- -D warnings
Finished `dev` profile [unoptimized + debuginfo] target(s) in 0.55s
(clippy exit 0, zero warnings)

$ cargo horizon-mod build --wasm
SDK c666da0 (build c666da0ce8ba97d5542e9d321d40f9df10455e29) in ./.horizon/sdk
Compiling copy_paste_repeat_horizon v1.0.0 (...)
Finished `horizon-wasm` profile [optimized] target(s) in 4.26s
Built ./target/horizon-mod/copy_paste_repeat.hmod

$ cargo horizon-mod check target/horizon-mod/copy_paste_repeat.hmod
copy_paste_repeat 1.0.0 (mod, API 0.2, both)
  3875804 bytes, SHA-256 310f3b9757d7145951e4aa280bba94b92d10c7c95237cc778c46c4c452a836c5, unsigned
  may add blocks, items, mob effects and entity types to your worlds
  WebAssembly code: runs sandboxed in the game, with time and memory limits; the registry check doesn't run it
(check exit 0, no warnings; MIT LICENSE is included in the bundle)
```

## Icon integrity

| File | Dimensions / mode | Bytes | SHA-256 prefix |
| --- | --- | --- | --- |
| `assets/copy_paste_repeat/textures/item/wand_copy.png` | 16×16 RGBA | 296 | `f613647ba30db933…` |
| `assets/copy_paste_repeat/textures/item/wand_paste_block.png` | 16×16 RGBA | 357 | `ee771402d489dabb…` |
| `assets/copy_paste_repeat/textures/item/wand_paste_entity.png` | 16×16 RGBA | 345 | `dc00728da016d49e…` |
| `icon.png` | 64×64 RGBA (nearest-neighbour upscale of copy icon) | 475 | `aba1fa1b7cf8c787…` |

All three 16×16 textures have transparent backgrounds, dark pixel outlines, no anti-aliasing/gradients and distinct SHA-256 values. Regenerate with `python3 tools/generate_icons.py`.

## Runtime status

Compiled, linted, unit-tested, packed and registry-checked against the exact 26.3 SDK. **Not executed inside the Horizon game client** on this box (no Horizon launcher/instance installed). See `README.md` → "Runtime test checklist" for the 15 in-game checks to run on a Horizon 26.3 instance. The registry check explicitly notes it does not execute the wasm.

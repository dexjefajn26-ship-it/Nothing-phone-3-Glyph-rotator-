# Glyph GIF Rotator

Turns the Glyph Matrix on the back of the **Nothing Phone (3)** into a rotating gallery of your
own GIFs and images.

- Your GIFs rotate on the Matrix with the screen **unlocked, locked or off**.
- A new random one (never the same twice in a row) every **minute**, and again whenever the
  screen turns on or off.
- It steps aside while a notification animation plays, so the two never overlap, and while
  GlyphMuseum is in the foreground.
- While the screen is off it holds a partial wake lock, so the animation stays smooth instead
  of stuttering when Android puts the CPU to sleep.

> Nothing Phone (3) only. It needs the Glyph Matrix (the dot display).

## Using it

1. Tap **Add GIFs or images** and pick your designs.
2. Switch **Rotation** on and grant the permissions it asks for (notifications, battery
   restriction, notification access, usage access).
3. Tap a design in the list to preview it on the Matrix for a few seconds.

The **Settings** card has sliders for how often the GIF changes (default 1 minute), the
Matrix brightness and a frame-rate cap. Lower brightness and a lower frame rate save battery.
There is also an experimental **frame cache** switch (off by default) that reuses prepared frames
instead of rebuilding them on every repaint, and an experimental **low-power CPU mode** that runs
the animation at background priority. Turn either off if the Matrix glitches or stutters. Identical
neighbouring frames are merged automatically, so the animation looks the same with fewer repaints.

## More features

- **Next GIF** button (also in the notification) to skip to another GIF right away.
- A switch on every GIF takes it in or out of the rotation without deleting it.
- **Create scrolling text** draws any text as a pixel-font marquee that scrolls across the Matrix.
- **Backup** exports your GIFs, scrolling texts and settings to one zip file and imports them back.

## Building

The Glyph Matrix SDK is not in this repository. See [`app/libs/README.md`](app/libs/README.md),
put `glyph-matrix-sdk-2.0.aar` in `app/libs/`, then:

```
./gradlew assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Design

Black, white and a single red accent. Headlines are set in Doto (a dot-matrix typeface) and
the rest in Space Mono, both under the SIL Open Font License (see `licenses/`).

## License

MIT, see [LICENSE](LICENSE). Third-party components are listed in [NOTICE](NOTICE).

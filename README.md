# Glyph GIF Rotator

Turns the Glyph Matrix on the back of the **Nothing Phone (3)** into a rotating gallery of your
own GIFs and images.

- Your GIFs rotate on the Matrix with the screen **unlocked or locked**.
- A new random one every chosen time.
- It steps aside while a notification animation plays, so the two never overlap, and while
  GlyphMuseum is in the foreground.
> Nothing Phone (3) only.

## Using it

1. Tap **Add GIFs or images** and pick your designs.
2. Switch **Rotation** on and grant the permissions it asks for (notifications, battery
   restriction, notification access, usage access).
3. Tap a design in the list to preview it on the Matrix for a few seconds.

The **Settings** card has sliders for how often the GIF changes (default 1 minute), the
Matrix brightness and a frame-rate cap. Lower brightness and a lower frame rate save battery.
There is also an experimental **frame cache** switch (off by default) that reuses prepared frames
instead of rebuilding them on every repaint, and an experimental **low-power CPU mode** that runs
the animation at background priority. It should save more battery. Does not cause any issues for me.

## More features

- **Next GIF** button (also in the notification) to skip to another GIF right away.
- A switch on every GIF takes it in or out of the rotation without deleting it.
- **Create scrolling text** draws any text as a pixel-font marquee that scrolls across the Matrix.
- **Backup** exports your GIFs, scrolling texts and settings to one zip file and imports them back.

Build by the code from https://github.com/ChichoXD/glyph-gif-rotator just changed to the functions i wanted.

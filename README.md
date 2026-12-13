# Volume Booster

An Android app that raises the phone's own media output using Android's loudness effect
(`LoudnessEnhancer`) attached to the global output mix, audio session 0. That is the same route
Volume Booster GOODEV uses: no root, and no rewriting of another app's audio.

## What it does

- One switch and one level, 0 to +12 dB.
- Once it is on it stays on: a foreground service, restored after a reboot, with the boost held
  while other apps play and while the screen is off.
- The ongoing notification carries on/off, quieter and louder, so the app never has to be opened
  to change the level. There is a quick settings tile for the same thing.
- A media volume row with a one-tap maximum.
- The status card says which route this particular phone accepted, in the platform's own terms.

## What it does not do

- No root.
- No internet permission. The app cannot phone home because the permission is not in the manifest.
- No ads, no analytics, no accounts, no paid anything.
- It does not promise a number of decibels. `LoudnessEnhancer` is a target gain with compression,
  so how much louder it sounds depends on the phone, the output route and the source material.

## When a phone refuses

`LoudnessEnhancer(0)` is deprecated in Android and some phones and ROMs refuse it with
`Cannot initialize effect engine ... Error: -3`. The app then tries the equaliser on the same mix,
lifting every band. If the mix itself is refused, it listens for players that announce their audio
session (`ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION`) and boosts those sessions one at a time. The
status card always says which of these happened, so a control that cannot work is never shown as if
it were working.

## Building

```
gradle assembleDebug
```

`assembleRelease` produces an unsigned APK unless a signing key is supplied through
`keystore.properties` or the `SOUNDBOOSTER_*` environment variables. See SIGNING.md.

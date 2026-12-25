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

## Routes, and how to tell which one worked

1. **System output mix** (audio session 0). Android accepts the effect here on many phones and
   silently ignores it on others, so the app reports this route as *attached*, not *working*.
2. **Player sessions.** Players announce their session with
   `ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION`; every announced session gets its own enhancer. This is
   the route that works where the output mix is refused.
3. **Test tone.** A tone played through this app's own `AudioTrack` with the enhancer on its
   session, switching the boost on and off every 2.5 seconds. This is the only route that proves the
   effect is audible on the phone in front of you.

The status card shows all three with the platform's own words, including the exact refusal
(`Cannot initialize effect engine ... Error: -3`) when a route is denied.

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

---

Built and maintained with help from [Muse](https://muse.ai/join), my personal AI agent — try it via my invite (referral code `1RPZ2J`; redeem in Settings within 48 hours of joining and we both get 1 billion Muse tokens).

# Signing

Release builds are signed with a key that is not in this repository and never will be.

| | |
| --- | --- |
| Alias | `volumebooster` |
| Certificate DN | CN=Volume Booster, O=Ansari Bilal, L=Ahmedabad, ST=Gujarat, C=IN |
| Certificate SHA-256 | `77:7B:8D:7F:0E:1F:B7:17:A4:40:49:CF:32:F4:A5:A4:DE:50:95:89:4E:B1:04:1E:E3:FE:C9:A9:4C:AE:9B:0C` |
| Keystore SHA-256 | `089b073de9b84ca842b28614560de41d1ba1e1bc7de63fc1eb96c96ba4e3373f` |
| Where the key lives | Private repository `Bilal140202/volumebooster-signing-backup` and the owner's Google Drive, apps/volume-booster |

Android only installs an update over an existing app when both are signed with the same key, so
losing this key ends the app's ability to update. It is kept in two separate accounts for that
reason.

## Building without the key

`gradle assembleDebug` needs nothing but the Android SDK, and `gradle assembleRelease` produces an
unsigned APK when no key is configured.

## Verify a download

```sh
apksigner verify --print-certs volume-booster-v1.0.0.apk
```

The SHA-256 digest must match the fingerprint above.

# Truck Home

A home screen for Android car stereos that keeps the **real Google Maps app** on the same page as your music, truck data, weather and apps.

![Truck Home with Google Maps directions, weather and the app dock](docs/screenshot.png)

*Screenshot from the Android emulator.*

## What it does

- **Google Maps on the page.** The normal Google Maps app, signed in to your own account, with turn-by-turn directions. No API key.
- **Music.** Album art, play, pause and skip for YouTube Music, Spotify and other players.
- **Live truck data.** Speed, battery, coolant and fuel from a paired OBDLink or ELM327 Bluetooth adapter. It only reads standard values.
- **Weather** for the next hours, from [Open-Meteo](https://open-meteo.com/).
- **Oil change reminder** with a GPS-based odometer estimate.
- **Home and Work buttons**, an app dock and a full app list.

## What you need

- A stereo with Android 10 or newer and Google Maps installed. It was built for a 768x1024 portrait screen.
- **Developer options > Enable freeform windows**, then a restart. Android needs this to show Maps in a window. Some stereos may not have the option.

It has been tested on one stereo (Eonon with Android 13, in a 2018 Ford F-150) and in the Android emulator. Other stereos may behave differently.

## Download

Get the APK from the [latest release](https://github.com/X4Applegate/truck-home/releases/latest), open it on the stereo and allow the install. Then follow **After installing** below. This is an early version, so keep your old home screen installed.

## Build it yourself

You need JDK 17, Gradle 8.10 and the Android SDK (platform 35).

```sh
gradle testReleaseUnitTest assembleRelease
```

Optional files in the project folder, both ignored by git:

- `signing.properties` with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`. Without it, the release APK is unsigned and can't be installed. For a quick try, use `gradle assembleDebug`.
- `places.txt` with one `Name|Address` per line. Add `-PwithPlaces` to the build command and the briefcase button shows a menu of these places. **Don't share an APK built this way:** anyone who has it can read the addresses.

## After installing

1. Press Home, choose **Truck Home**, then **Always**.
2. Allow location, Bluetooth and notifications.
3. On the music tab, turn on music controls. If Android blocks it, open App info > ⋮ > **Allow restricted settings**.
4. Tap **Connect OBDLink** and pick your paired adapter. Close other OBD apps first, because the adapter usually talks to one app at a time.

To go back, open the settings (sliders icon) and tap **Switch to another home screen**.

## Good to know

- Android keeps the size of a window that is already open. If the map is the wrong size, close it with its X.
- The fuel level is averaged over a few minutes, because fuel moves around in the tank while driving.
- If Google Maps keeps taking the whole screen, Truck Home stops opening it by itself and shows a **Try again** button.
- Google Maps shows more road with a smaller **Display size** in the stereo's settings.

## Privacy

No ads, accounts or analytics. Addresses, miles and settings stay on the stereo. Truck Home uses GPS for speed and miles, also while other apps are in front, and stops after about 20 minutes parked with the home screen hidden. For weather, your position is rounded to about 1 km and sent to Open-Meteo, which also sees the stereo's internet address. Searches and directions go to the Google Maps app. Android calls the music permission "notification access"; Truck Home uses it for media controls and does not read your notifications.

## Safety

Set your route and music while parked. Speed, fuel, odometer and other values are estimates or adapter readings, so always trust the vehicle's own gauges. Use at your own risk.

## License

[Apache License 2.0](LICENSE). See [NOTICE](NOTICE) for icon credits.

Truck Home is an independent project. It is not affiliated with Google, Ford, OBDLink or Eonon.

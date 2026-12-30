# Truck Home

A home screen for Android car stereos that keeps the **real Google Maps app** on the same page as your music, truck data, weather and apps.

![Truck Home with Google Maps directions, weather and the app dock](docs/screenshot.png)

*Screenshot from the Android emulator with example values.*

## What it does

- **Google Maps on the page.** The normal Google Maps app, signed in to your own account, with turn-by-turn directions. No API key.
- **Music.** Album art, play, pause and skip for YouTube Music, Spotify and other players.
- **Live truck data.** Battery, coolant and fuel on the home page, and speed at the top, from a paired OBDLink or ELM327 Bluetooth adapter. It only reads; it never changes anything in the vehicle.
- **Tire pressure** for all four tires on the home page. Read from Ford's own values and compared with the display of a 2018 F-150. Other vehicles may not answer.
- **Dashboard page.** Swipe left on the bottom card for RPM, gear, transmission temperature, fuel trims, fuel pressure and more. Tap a big number to choose what it shows. Trouble codes are shown with a short explanation.
- **Weather** for the next hours with the town name, from [Open-Meteo](https://open-meteo.com/).
- **Second battery.** Charge, voltage and charger state from Victron SmartShunt and Orion Smart devices (Instant readout, read-only).
- **Quick start.** The last weather, app icons and tire pressures are shown at once after a start. Older tire values are gray until the truck sends new ones.
- **Oil change reminder** with a GPS-based odometer estimate.
- **Home and Work buttons**, an app dock and a full app list.
- **Your look.** Dark, Black or Light theme, eight colors, and a plain, patterned or photo background.
- **Other map apps.** Pick Waze or another map app instead of Google Maps. Not every app works in a window.
- **A setup guide** at the first start. Every choice can be changed later in the settings.

## What you need

- A stereo with Android 10 or newer and Google Maps installed. It was built for a 768x1024 portrait screen.
- **Developer options > Enable freeform windows**, then a restart. Android needs this to show Maps in a window. Some stereos may not have the option.

It has been tested on one stereo (Eonon with Android 13, in a 2018 Ford F-150) and in the Android emulator. Other stereos may behave differently.

![The dashboard page with engine values, tires and trouble codes](docs/dashboard.png)

*Dashboard with example values.*

## Download

Get the APK from the [latest release](https://github.com/X4Applegate/truck-home/releases/latest), open it on the stereo and allow the install. Then follow **After installing** below. What's new is in the [changelog](CHANGELOG.md). This is an early version, so keep your old home screen installed.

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
2. Follow the setup guide. You can skip any page and run it again from the settings.
3. If Android blocks the music controls, open App info > ⋮ > **Allow restricted settings**.
4. Close other OBD apps first, because the adapter usually talks to one app at a time.

To go back, open the settings (sliders icon), then **Stereo and permissions**, and tap **Switch to another home screen**.

## Good to know

- Android keeps the size of a window that is already open. If the map is the wrong size, close it with its X.
- The fuel level is averaged over a few minutes, because fuel moves around in the tank while driving.
- If Google Maps keeps taking the whole screen, Truck Home stops opening it by itself and shows a **Try again** button.
- Google Maps shows more road with a smaller **Display size** in the stereo's settings.

## Privacy

No ads, accounts or analytics. Addresses, miles and settings stay on the stereo. Truck Home uses GPS for speed and miles, also while other apps are in front, and stops after about 20 minutes parked with the home screen hidden. For weather, your position is rounded to about 1 km and sent to Open-Meteo, which also sees the stereo's internet address. For the town name, the same rounded position goes to Android's own place lookup, on most stereos a Google service. The last weather and its position, app icons and tire pressures are kept on the stereo for the next start. Searches and directions go to the map app you chose. A background photo is copied into the app and stays on the stereo. Android calls the music permission "notification access"; Truck Home uses it for media controls and does not read your notifications. The Bluetooth permission is for the OBD adapter and the second battery.

## Safety

Set your route and music while parked. Speed, fuel, odometer and other values are estimates or adapter readings, so always trust the vehicle's own gauges and warning lights. Trouble code texts are short hints, not a diagnosis. Use at your own risk.

## Author and license

Created and maintained by **Richard Applegate** ([@X4Applegate](https://github.com/X4Applegate)). Copyright 2026 Richard Applegate.

[Apache License 2.0](LICENSE). See [NOTICE](NOTICE) for icon credits.

Truck Home is an independent project. It is not affiliated with Google, Ford, OBDLink, Victron or Eonon.

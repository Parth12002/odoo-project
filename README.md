# Ad Auto

Automates: game screen -> tap SKIP -> rewarded ad plays -> close ad -> repeat.

## Get the APK (phone only, free)
1. Create a free GitHub account, make a new repository, upload ALL files of this folder (keep the .github folder).
2. Open the repo > Actions tab > "Build APK" > wait ~3 min > download artifact "AdAuto-apk" (a zip containing app-debug.apk).
3. Unzip, install the APK (allow "install unknown apps").
(Or open the folder in Android Studio and press Run.)

## First-time setup on the phone
1. Open Ad Auto > "Turn on accessibility service" > Installed apps > Ad Auto > ON.
   Android 13+: if it is greyed out, go to Settings > Apps > Ad Auto > menu (3 dots) > "Allow restricted settings", then retry.
2. "Choose game".
3. Skip position: default is 84% from left, 94% from top (matches your recording). Use "Test tap" to check it hits the button.
4. START. Stop any time with STOP in the app or by turning the service off.

Tips: set Screen timeout to the maximum and keep the phone charging.

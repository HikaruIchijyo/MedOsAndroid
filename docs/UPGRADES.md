# Download and upgrade MedOS

Bookmark this page for the latest downloadable package for your platform. Sign in to GitHub with the account that accepted the Living-Book invitation. Installing the app does not require Git, Android Studio, or a GitHub token. If a download shows 404, check that you are signed into the invited account. [Repository invitation](https://github.com/sarangdoctor/Living-Book/invitations)

| Platform | GitHub download | Release status |
| --- | --- | --- |
| Android | A new signed GitHub update is pending review. Keep using the app you have installed. | Version 1.2.0 was a historical pre-release. [Android update status](https://github.com/sarangdoctor/Living-Book/issues/12) |
| Windows | A GitHub update package is pending. Keep using the app you have installed. | 1.1.4 and 1.1.5 are source checkpoints. [Windows update status](https://github.com/sarangdoctor/Living-Book/issues/11) |
| macOS | A GitHub installation package is pending. | [Mac handoff source and verification steps](https://github.com/sarangdoctor/Living-Book/blob/codex/windows-collaboration/docs/MAC-FRONTEND-HANDOFF.md) |

## Update on Android when a package is available

1. Keep your existing MedOS installation. Once the Android row links to an approved release, sign in to GitHub on your phone and download its signed APK.
2. Open the downloaded file. If Android asks for permission to install from your browser or file manager, allow it for that app, install the update, and turn the permission off again if you enabled it.
3. Choose **Update** when prompted. Reopen MedOS and check your saved progress. Android can update an existing copy when the app ID and signing identity match and the version is compatible.
4. If Android reports an incompatible signature, refuses the update, or the installed version is newer, stop and keep your existing copy. Tell the maintainer your installed version and the error. Uninstalling can erase app data. [How Android app updates work](https://developer.android.com/google/play/app-updates)

For an optional integrity check, compare the downloaded APK's SHA-256 with the value in its release notes.

## Update on Windows when a package is available

The Windows row will link to a versioned GitHub Release with the update file, supported starting versions, package checksum, and instructions. Follow that release's backup and installation steps. Open MedOS again and verify that your books, settings, and study progress are available. For now, use the [version index](VERSIONS.md) to inspect Windows source and original package records.

## How future updates appear here

The maintainer reviews a release, tests an upgrade from a supported older version, attaches the approved package to its own GitHub Release, and updates this page. Check this page again whenever you want to look for an update. Downloads are manual. The private repository uses your GitHub browser session for access, and the packages install on your device. [All GitHub Releases](https://github.com/sarangdoctor/Living-Book/releases)

# MedOS

MedOS is an offline medical reference and study app. The desktop app uses Next.js and FastAPI. The native Android app uses Kotlin and Jetpack Compose.

## Start here

| If you want to | Open |
| --- | --- |
| Update the app from GitHub | [Download and upgrade MedOS](docs/UPGRADES.md) |
| Find an older version | [Version index](docs/VERSIONS.md) |
| Find development source or recover earlier work | [Source library](docs/SOURCE-LIBRARY.md) and [project map](docs/PROJECT-MAP.md) |
| Report a problem or pick up a task | [GitHub Issues](https://github.com/sarangdoctor/Living-Book/issues) |
| Contribute as a developer or with an AI tool | [Contribution guide](CONTRIBUTING.md) and [repository instructions](AGENTS.md) |
| Review work, check project health, or publish a release | [Maintainer guide](docs/MAINTAINER.md) |

## Using MedOS

Use the [upgrade guide](docs/UPGRADES.md) for the current GitHub download and Windows package status. For an existing Windows installation, use the MedOS shortcut. On earlier portable folders, launch with the package’s `START.bat`. Use the Windows guide that matches your installed version.

- [Windows 1.1.4 user guide](https://github.com/sarangdoctor/Living-Book/blob/8d193d00b119ce6132cfbf76246b06f79d86216a/MedOS_USER_GUIDE.md)
- [Windows source setup](docs/DESKTOP-DEVELOPMENT.md)
- [Android source and testing](https://github.com/sarangdoctor/Living-Book/blob/codex/android-collaboration/phone/CONTRIBUTING.md)

Keep your books, data packs, accounts, and study progress in your local installation. Store credentials and signing keys in private configuration and release storage. The repository is for source, documentation, review, and release records.

## Working on MedOS

Read `AGENTS.md` and `CONTRIBUTING.md` before changing files. Use one assigned issue and one branch for each task. Open a pull request with the changes, test evidence, project health, and any follow-up. The project map identifies the correct starting point when a platform baseline is still in review.

## Android development

Open the native project in [phone](phone/). See the [Android setup and workflow](phone/CONTRIBUTING.md) and [Android testing guide](phone/docs/testing.md).

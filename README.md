# MedOS

MedOS is an offline medical reference and study app. The desktop app uses Next.js and FastAPI. The native Android app uses Kotlin and Jetpack Compose.

## Start here

| If you want to | Open |
| --- | --- |
| Find a version or download an available app build | [Version index](docs/VERSIONS.md) and [GitHub Releases](https://github.com/sarangdoctor/Living-Book/releases) |
| Find the current source or recover earlier work | [Project map and branch inventory](docs/PROJECT-MAP.md) |
| Report a problem or pick up a task | [GitHub Issues](https://github.com/sarangdoctor/Living-Book/issues) |
| Contribute as a developer or with an AI tool | [Contribution guide](CONTRIBUTING.md) and [repository instructions](AGENTS.md) |
| Review work, check project health, or publish a release | [Maintainer guide](docs/MAINTAINER.md) |

## Using MedOS

Choose the version and platform in the version index. Android release pages list the signed APK and checksum. Windows source checkpoints and the original installer records have separate entries in the index. Use the release instructions and verification notes for the package you have. For an existing Windows installation, use the MedOS shortcut. On earlier portable folders, launch with the package’s `START.bat`. Use the Windows guide that matches your installed version. For source checkout instructions, use the platform guide for your branch.

- [Windows 1.1.4 user guide](https://github.com/sarangdoctor/Living-Book/blob/8d193d00b119ce6132cfbf76246b06f79d86216a/MedOS_USER_GUIDE.md)
- [Windows source setup](https://github.com/sarangdoctor/Living-Book/blob/codex/windows-collaboration/README.md#developing-from-source)
- [Android source and testing](https://github.com/sarangdoctor/Living-Book/blob/codex/android-collaboration/phone/CONTRIBUTING.md)


Keep your books, data packs, accounts, study progress, credentials, and signing keys in your local installation. The repository is for source, documentation, review, and release records.

## Working on MedOS

Read `AGENTS.md` and `CONTRIBUTING.md` before changing files. Use one assigned issue and one branch for each task. Open a pull request with the changes, test evidence, project health, and any follow-up. The project map identifies the correct starting point when a platform baseline is still in review.

## Android development

Open the native project in [phone](phone/). See the [Android setup and workflow](phone/CONTRIBUTING.md) and [Android testing guide](phone/docs/testing.md).

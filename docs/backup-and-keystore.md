# Backing up Morphe and your keystore

Everything Morphe knows lives in its own app data: your settings, your patch sources, your
patch selections, and the keystore every patched APK is signed with. Uninstalling Morphe or
clearing its data takes all of it, and the keystore is the one piece you cannot recreate.

Back it up before you reinstall Morphe, move to another device, or reset your phone.

## Why the keystore matters

Morphe signs every APK it produces with a keystore it generated on first use. Android
compares signatures when installing, so:

- **Same keystore** - a repatched build installs straight over the previous one as an
  update, and the app keeps its data.
- **Different keystore** - Android refuses. The only way to install is to uninstall the
  patched app first, which erases its data.

Reinstalling Morphe or clearing its storage generates a new keystore. Without an exported
copy, every app you patched before becomes un-updatable in place.

> [!TIP]
> Apps installed through [root mount](installers.md#root-mount-in-detail) are unaffected,
> because they are mounted over the stock app rather than installed.

## Exporting the keystore

Open **Settings → Signing key**, in the **Backup** section. The page shows the key Morphe
signs with: its alias, the date it was created, and its SHA-256 fingerprint. The badge beside
the alias is tinted from that fingerprint, so two different keys look different at a glance.
Tap **Export** and Morphe writes a `Morphe.p12` file wherever you choose.

<p align="center">
  <img src="images/backup-and-keystore/01-signing-key.jpg" width="320" alt="Signing key page with the key fingerprint" />
</p>

Under the key the page tells whether a file holds a copy of it: one you exported, the one you
imported it from, or one in the automatic backup folder. Exports made before Morphe kept track of
them do not count, so export the key once more to have it on record.

Next come the patched apps signed with this key and, apart from them, those signed with another
one, which cannot be updated until you import their key or uninstall them.

Until you patch your first app there is no key yet, and the page only offers **Import**.

> [!TIP]
> To check that two devices sign with the same key, compare the fingerprints this page shows on
> each of them.

> [!WARNING]
> Treat this file as private. Anyone holding it can sign APKs that your device will accept as
> updates to your patched apps.

## Importing the keystore

On the same page tap **Import** and pick the file. Morphe detects the format and first tries
the alias and password combinations it knows, so a keystore it exported itself usually
imports without a prompt. When none of them opens the file, the **Enter keystore credentials**
dialog asks for:

- **Username (Alias)**
- **Password**

Keystores Morphe generated use `Morphe` as both alias and password. A mismatch is reported
as **Incorrect keystore credentials**.

The imported key replaces the current one. If that one has no copy on record, Morphe asks first,
since nothing could bring it back. Once the new key is in, the page shows its details.

## Using the same key in Morphe Desktop

Morphe Desktop generates a key of its own, so Android refuses to install an APK patched there
over an app patched here, and the other way around. Sign with one key in both to avoid that:

1. **Export** the key here and move the file to your computer.
2. In Morphe Desktop, open **Settings → Advanced → Signing**, click **Browse** and select it.

To keep the Desktop key instead, click **Export** in that same Desktop section, move the file
to your phone and **Import** it here. Apps already installed with the key you stop using have to
be uninstalled once, which erases their data.

> [!NOTE]
> Only the key is shared. Each app keeps its own record of what it patched, so Morphe does not
> know which patches a build made in Desktop has.

## Backing up your settings

**Settings → Morphe settings**, next to **Signing key**, has an **Export** and an **Import** row.
Either opens a page that lists what a backup can carry, each with a checkbox:

| Section | What it holds |
| --- | --- |
| **Appearance** | Theme, colors, background and language |
| **Home screen** | App groups, hidden apps, sorting and the home screen toggles |
| **Patching and installing** | Installer, patcher, file picker and saved APK settings, completion sounds, the games button |
| **Updates** | Manager prereleases and background update checks |
| **Sources** | Custom patch sources, their categories and prerelease choices, and the access tokens when allowed |
| **Patch selections** | Chosen patches and their options for every app |

Every section is ticked to begin with. **Export** writes only the ticked ones to a
`morphe_manager_settings.json`. **Import** applies only the ticked sections the file carries,
so you can, for example, bring back just your sources and leave everything else as it is.

When **Sources** or **Patch selections** is ticked, Morphe asks how to apply them:

| Mode | Effect |
| --- | --- |
| **Replace existing** | Match the backup exactly. Anything missing from the backup is removed |
| **Merge with existing** | Add what the backup has, leave your current items unchanged |

Unticked sections are left untouched in either mode.

The keystore is not part of that file. It is exported on its own, as above, so a settings
backup carries neither the signing key nor its credentials. The **Signing key** row under the
checkboxes opens its page.

> [!NOTE]
> Access tokens are only included if you turned on **Include in settings export** on the
> **Access tokens** page. If you did, keep the exported file private, it contains them.

### Automatic backup

Turn on **Back up automatically** on the same page and pick a folder. Morphe then saves a copy
there when you leave it after changing something, and keeps the newest five.

- **Folder** - where the copies go.
- **Backup frequency** - how long Morphe waits at least before making the next copy.
- **Include signing key** - saves the key beside the settings. Morphe asks first, because anyone
  who gets that file can sign updates for your patched apps.
- **Back up now** - saves a copy right away.

## Backing up patch selections

Saved patch selections and patch options survive uninstalling a patched app, and travel with
the settings backup while **Patch selections** is ticked. They can also be moved on their own:
**Settings → Patch selections**, in Expert mode, lists them per app and per source,
with its own export and import, and the same **Replace** or **Merge** choice, see
[Storage and saved data](storage-and-saved-data.md#patch-selections).

This is what makes a repatch reproduce the build you had, so include it if you care about
your Expert mode choices.

## Saved APKs

**Settings → Storage management** also keeps the APK copies, controlled by two switches:

- **Keep original APKs** - the pre-patch file, so repatching does not need a new download.
  One version per app is kept.
- **Keep patched APKs** - a copy of the result, so it can be exported or reinstalled without
  patching again.

Both lists let you export the files, individually or as a zip, and delete what you no longer
need, see [Storage and saved data](storage-and-saved-data.md).

## A complete backup

1. **Keystore** - the one thing that cannot be regenerated.
2. **Morphe settings** with every section ticked - your configuration, patch sources and
   patch selections.
3. Optionally, exported **patched or original APKs**.

## Restoring on a new device

1. Install Morphe.
2. Import the **keystore** first, before patching anything, so new builds match what your
   old device installed.
3. Import **Morphe settings**. Your custom patch sources come back and start updating, and
   your patch selections are applied after them.
4. Patch as usual, see [Updating a patched app](updating-patched-apps.md).

> [!NOTE]
> Selections for a custom source can only be applied once that source has loaded. If some
> are missing right after the import, import the file again with only **Patch selections**
> ticked.

## Troubleshooting

| Problem | What to do |
| --- | --- |
| "Incorrect keystore credentials" | The alias or password does not match. Morphe's own keystores use `Morphe` for alias and password |
| "Failed to import keystore" | The file is not a keystore Morphe can read. Pick the one you exported |
| The **Signing key** page offers no **Export** | Morphe has not generated a key yet. Patch an app once, then export |
| Signature conflict after reinstalling Morphe | The keystore changed. Import your backup, then patch again. Without a backup, uninstall the patched app and start fresh |
| Imported settings removed sources you still wanted | **Replace existing** matches the backup exactly. Use **Merge with existing** to keep what you have |
| Patch selections did not come back | Tick **Patch selections** both when exporting and when importing Morphe settings, or restore them from **Settings → Patch selections** in Expert mode |

## Next steps

- [Updating a patched app](updating-patched-apps.md)
- [Managing patch sources](patch-sources.md)
- [Choosing how patched apps are installed](installers.md)

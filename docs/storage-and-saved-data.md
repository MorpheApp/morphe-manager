# Storage and saved data

Morphe keeps more than the app itself: the original APKs it patched, the patched results,
downloaded patch bundles, your keystore, and the patch selections you made per app. All of it
is visible, and most of it can be cleared, from **Settings → Storage management**, and the
patch selections from **Settings → Patch selections** in Expert mode.

## Storage management

<p align="center">
  <img src="images/storage-and-saved-data/01-storage-management.jpg" width="320" alt="Storage management page with usage by category" />
</p>

**Storage management** shows where the space went, broken down by category:

| Category | What it holds |
| --- | --- |
| **Original APKs** | Pre-patch files kept for repatching, one version per app |
| **Patched APKs** | Copies of the results, for export or reinstall |
| **Patch bundles** | The patches downloaded from your sources |
| **Signing keystore** | The key every patched APK is signed with |
| **App data** | Morphe's own settings and database |
| **Network cache** | HTTP responses cached to speed up updates |
| **External installer cache** | APK copies staged for third-party installers |
| **Patcher workspace** | Patcher runtime files and orphaned scratch data |
| **Temporary files** | Working files created during patching |

The last four are caches, listed under **Caches** further down with a **Clear** button each.
**Clear all caches** frees them in one go, and Morphe spells out what that means: cached network
responses, staged installer copies, and temporary files go, while **original and patched APKs are
kept**.

**Open Android app storage** hands you over to the system screen, where clearing data wipes
everything, including the keystore, see
[Backing up Morphe and your keystore](backup-and-keystore.md).

> [!TIP]
> If Morphe takes more space than you expect, it is almost always the saved APKs. A single
> patched YouTube is well over 150 MB, and Morphe may hold both the original and the result.

## Saved APKs

The **Saved APKs** section of the same page holds two switches and, under each, a row that
opens the saved copies. **Original APKs** and **Patched APKs** each open a list with per-app
entries and their sizes, plus the total at the top.

Each entry offers what makes sense for it: **Export** to write the APK somewhere, **Share**,
**Install** or **Reinstall** for a patched build, **Mount** for a root mount install,
**Uninstall**, and **Delete** to drop the saved copy. **Delete all** clears the whole list,
and you can export a selection as a zip, `morphe-patched-apks.zip` or
`morphe-original-apks.zip`.

Whether these copies are kept at all is up to the two switches, both on by default:

- **Keep original APKs** - saves the pre-patch APK so repatching does not ask for the file
  again. One version per app is kept.
- **Keep patched APKs** - saves a copy of the result for later export or reinstall, also when
  you leave the completion screen without installing. A build you do not install never replaces
  the copy of a patched app that is still installed.

> [!NOTE]
> Deleting an original APK means the next patch of that app needs a fresh download, see
> [Updating a patched app](updating-patched-apps.md).

## Patch selections

**Settings → Patch selections**, shown in place of **Patch options** while Expert mode is on,
lists the apps you saved patches and patch options for. These survive uninstalling the patched
app, which is what lets a repatch reproduce your previous build.

Tap an app to unfold a row for every source it has a selection from and for every set you kept
for it. Tapping a row opens the patches and options it holds, so you can see exactly what is
stored before touching it.

The menu of a source's row offers:

- **Copy** - fills this entry from another saved selection, as **Copy into** in
  [the Selections panel](patching-expert-mode.md#the-selections-panel) does. Only patches that
  exist in both are copied.
- **Import** and **Export** - a JSON file of this selection and its options. Importing asks
  whether to **Replace existing** or **Merge with existing**, exactly like the settings
  backup.
- **Reset** - drops what is saved for this source of the app.

A set is only renamed or deleted here, since you switch to it from the Selections panel.

**Import** and **Export** at the bottom of the page cover every app at once, and **Reset** in the
header drops everything. To reset only some apps, long-press one and select the others. Morphe
lists what will be deleted and asks for confirmation.

Resetting a selection does not touch the installed app. The next time you patch it, Expert
mode simply starts from the recommended selection again, see
[Patching an app in Expert mode](patching-expert-mode.md).

## Next steps

- [Backing up Morphe and your keystore](backup-and-keystore.md)
- [Updating a patched app](updating-patched-apps.md)

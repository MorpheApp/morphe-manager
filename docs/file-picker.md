# Using the built-in file picker

Morphe uses Android's own file picker by default. If that picker hides your Downloads
folder, refuses to open an APK, or simply gets in your way, Morphe has its own browser that
reads storage directly.

## Turning it on

**Settings → Custom file picker**, in the **Files** section. From then on, every place that
asks for a file or a folder, selecting an APK, importing a keystore, or pointing a patch at
an icon folder, opens Morphe's picker instead. Turning on Expert mode turns it on too, unless
you have set this switch yourself before.

## Browsing

<p align="center">
  <img src="images/file-picker/01-select-folder.jpg" width="320" alt="The built-in picker in folder selection mode with the sort menu open" />
</p>

The path along the top shows where you are, one step per folder, and tapping a step jumps back
to it. The button at its start, **Storages**, lists the usual entry points: **Internal
storage**, **SD card**, and **Root (/)**.

The header holds:

- **Search** - filters what is listed.
- **Sort** - **Name (A-Z)** or **(Z-A)**, **Size** largest or smallest first, and **Date**
  newest or oldest first. The same menu holds **Show hidden files**, for folders and files
  starting with a dot, and **Refresh**, which re-reads the current directory, as pulling the
  list down does.
- **New folder** - while a folder is being picked, creates one here and opens it.

## Picking

What the picker returns depends on what asked for it:

- **A file** - tap it, for example the APK you downloaded or a keystore you exported.
- **Several files** - tick the ones you want and tap **Select 2 files** at the bottom, for
  example to add several patch bundles at once.
- **A folder** - navigate into the folder you want and tap **Select folder** at the bottom.
  This is what the branding options use, see
  [Creating a custom app icon](custom-app-icon.md).

The arrow in the header leaves without selecting anything, while the back gesture goes up one
folder first.

## Troubleshooting

| Problem | What to do |
| --- | --- |
| "Cannot read this directory" | Android restricts some paths. Move the file somewhere accessible, such as the root of internal storage |
| "No files here" but you expect files | The folder may hold only hidden entries. Enable **Show hidden files** in the sort menu |
| Your file does not show up | The picker filters by what the caller asked for. Check you are looking for the right file type |

## Next steps

- [Patching an app in Simple mode](patching-simple-mode.md)
- [Backing up Morphe and your keystore](backup-and-keystore.md)

/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.data.room

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import app.morphe.manager.data.room.apps.installed.SelectionPayload

val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS original_apks (
                package_name TEXT NOT NULL,
                version TEXT NOT NULL,
                file_path TEXT NOT NULL,
                last_used INTEGER NOT NULL,
                file_size INTEGER NOT NULL,
                PRIMARY KEY(package_name)
            )
            """.trimIndent()
        )
    }
}

val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Drop tables related to downloader plugins, patch profiles and downloaded apps
        db.execSQL("DROP TABLE IF EXISTS trusted_downloader_plugins")
        db.execSQL("DROP TABLE IF EXISTS patch_profiles")
        db.execSQL("DROP TABLE IF EXISTS downloaded_app")
    }
}

val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Add bundle_version column to applied_patch table
        db.execSQL("ALTER TABLE applied_patch ADD COLUMN bundle_version TEXT")

        // Add patched_at column to installed_app table
        db.execSQL("ALTER TABLE installed_app ADD COLUMN patched_at INTEGER")
    }
}

val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Clean up duplicate/legacy data where package_name is a patched name
        // Keep only records where package_name matches original_package_name in installed_app

        // For patch_selections table
        db.execSQL("""
            DELETE FROM patch_selections 
            WHERE package_name IN (
                SELECT ia.current_package_name
                FROM installed_app ia 
                WHERE ia.current_package_name != ia.original_package_name
            )
        """)

        // For option_groups table
        db.execSQL("""
            DELETE FROM option_groups 
            WHERE package_name IN (
                SELECT ia.current_package_name
                FROM installed_app ia 
                WHERE ia.current_package_name != ia.original_package_name
            )
        """)
    }
}

val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS seen_patches (
                patch_bundle INTEGER NOT NULL,
                package_name TEXT NOT NULL,
                patch_name TEXT NOT NULL,
                PRIMARY KEY(patch_bundle, package_name, patch_name),
                FOREIGN KEY(patch_bundle) REFERENCES patch_bundles(uid) ON DELETE CASCADE
            )
            """.trimIndent()
        )
    }
}

val MIGRATION_12_13 = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS apk_signatures (
                file_path TEXT NOT NULL,
                file_size INTEGER NOT NULL,
                last_modified INTEGER NOT NULL,
                hashes TEXT NOT NULL,
                PRIMARY KEY(file_path)
            )
            """.trimIndent()
        )
    }
}

val MIGRATION_13_14 = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Existing records fill their name in the next time they are written
        db.execSQL("ALTER TABLE installed_app ADD COLUMN app_label TEXT")
    }
}

val MIGRATION_14_15 = object : Migration(14, 15) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Records predating the flag describe the install their app has, renamed by patches or
        // not. Runs that produce a copy from here on say so themselves
        db.execSQL("ALTER TABLE installed_app ADD COLUMN is_clone INTEGER NOT NULL DEFAULT 0")

        // The patches a record was built with are the only trace left of why it was renamed, and
        // the patch that copies an app is named here because no record kept anything else of it.
        // Both stores are read: applied_patch drops patches whose source is gone, while the
        // payload keeps every name but only exists on records written since it was introduced
        db.execSQL(
            """
            UPDATE installed_app SET is_clone = 1
            WHERE current_package_name != original_package_name
                AND (
                    selection_payload LIKE '%"Clone app"%'
                    OR EXISTS (
                        SELECT 1 FROM applied_patch
                        WHERE applied_patch.package_name = installed_app.current_package_name
                            AND applied_patch.patch_name = 'Clone app'
                    )
                )
            """.trimIndent()
        )
    }
}

val MIGRATION_15_16 = object : Migration(15, 16) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Only the sources an app is kept from are stored, so an empty table is the state every
        // app starts in: every source it has patches in is offered to it
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS app_source_mutes (
                patch_bundle INTEGER NOT NULL,
                package_name TEXT NOT NULL,
                PRIMARY KEY(patch_bundle, package_name),
                FOREIGN KEY(patch_bundle) REFERENCES patch_bundles(uid) ON DELETE CASCADE
            )
            """.trimIndent()
        )
    }
}

val MIGRATION_16_17 = object : Migration(16, 17) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Empty entries were written whenever the package manager reported no signers, archives
        // that verify included, so they are dropped and read again under the verifying check
        db.execSQL("DELETE FROM apk_signatures WHERE hashes = ''")
    }
}

val MIGRATION_17_18 = object : Migration(17, 18) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Every source brought new apps until now, which is what a source without a row does
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS source_app_lists (
                patch_bundle INTEGER NOT NULL,
                known_apps TEXT NOT NULL,
                unseen_apps TEXT NOT NULL,
                PRIMARY KEY(patch_bundle),
                FOREIGN KEY(patch_bundle) REFERENCES patch_bundles(uid) ON DELETE CASCADE
            )
            """.trimIndent()
        )
    }
}

val MIGRATION_18_19 = object : Migration(18, 19) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // auto_update has gone unused since every remote source updates on its own. The table is
        // rebuilt without it, as DROP COLUMN needs SQLite 3.35. Foreign keys are only switched on
        // once the database opens, so dropping the old table leaves the rows that refer to it alone
        db.execSQL(
            """
            CREATE TABLE patch_bundles_new (
                uid INTEGER NOT NULL,
                name TEXT NOT NULL,
                display_name TEXT,
                version TEXT,
                source TEXT NOT NULL,
                enabled INTEGER NOT NULL,
                sort_order INTEGER NOT NULL,
                created_at INTEGER,
                updated_at INTEGER,
                PRIMARY KEY(uid)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            INSERT INTO patch_bundles_new
                (uid, name, display_name, version, source, enabled, sort_order, created_at, updated_at)
            SELECT uid, name, display_name, version, source, enabled, sort_order, created_at, updated_at
            FROM patch_bundles
            """.trimIndent()
        )
        db.execSQL("DROP TABLE patch_bundles")
        db.execSQL("ALTER TABLE patch_bundles_new RENAME TO patch_bundles")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS selection_sets (
                uid INTEGER NOT NULL,
                package_name TEXT NOT NULL,
                name TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                PRIMARY KEY(uid)
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS index_selection_sets_package_name_name " +
                    "ON selection_sets (package_name, name)"
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS selection_set_patches (
                selection_set INTEGER NOT NULL,
                patch_bundle INTEGER NOT NULL,
                patch_name TEXT NOT NULL,
                PRIMARY KEY(selection_set, patch_bundle, patch_name),
                FOREIGN KEY(selection_set) REFERENCES selection_sets(uid) ON DELETE CASCADE,
                FOREIGN KEY(patch_bundle) REFERENCES patch_bundles(uid) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS index_selection_set_patches_patch_bundle " +
                    "ON selection_set_patches (patch_bundle)"
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS selection_set_options (
                selection_set INTEGER NOT NULL,
                patch_bundle INTEGER NOT NULL,
                patch_name TEXT NOT NULL,
                `key` TEXT NOT NULL,
                value TEXT NOT NULL,
                PRIMARY KEY(selection_set, patch_bundle, patch_name, `key`),
                FOREIGN KEY(selection_set) REFERENCES selection_sets(uid) ON DELETE CASCADE,
                FOREIGN KEY(patch_bundle) REFERENCES patch_bundles(uid) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS index_selection_set_options_patch_bundle " +
                    "ON selection_set_options (patch_bundle)"
        )
    }
}

val MIGRATION_19_20 = object : Migration(19, 20) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE patch_bundles ADD COLUMN removed INTEGER NOT NULL DEFAULT 0")

        // Selections and options lose the per app and source group rows they hung from: each row
        // names its app and source itself, the way seen patches and set patches already do
        db.execSQL(
            """
            CREATE TABLE selected_patches_new (
                patch_bundle INTEGER NOT NULL,
                package_name TEXT NOT NULL,
                patch_name TEXT NOT NULL,
                PRIMARY KEY(patch_bundle, package_name, patch_name),
                FOREIGN KEY(patch_bundle) REFERENCES patch_bundles(uid) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            INSERT OR IGNORE INTO selected_patches_new (patch_bundle, package_name, patch_name)
            SELECT ps.patch_bundle, ps.package_name, sp.patch_name
            FROM selected_patches sp JOIN patch_selections ps ON ps.uid = sp.selection
            """.trimIndent()
        )
        db.execSQL("DROP TABLE selected_patches")
        db.execSQL("DROP TABLE patch_selections")
        db.execSQL("ALTER TABLE selected_patches_new RENAME TO selected_patches")

        db.execSQL(
            """
            CREATE TABLE options_new (
                patch_bundle INTEGER NOT NULL,
                package_name TEXT NOT NULL,
                patch_name TEXT NOT NULL,
                `key` TEXT NOT NULL,
                value TEXT NOT NULL,
                PRIMARY KEY(patch_bundle, package_name, patch_name, `key`),
                FOREIGN KEY(patch_bundle) REFERENCES patch_bundles(uid) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            INSERT OR IGNORE INTO options_new (patch_bundle, package_name, patch_name, `key`, value)
            SELECT og.patch_bundle, og.package_name, o.patch_name, o.`key`, o.value
            FROM options o JOIN option_groups og ON og.uid = o.`group`
            """.trimIndent()
        )
        db.execSQL("DROP TABLE options")
        db.execSQL("DROP TABLE option_groups")
        db.execSQL("ALTER TABLE options_new RENAME TO options")

        // The patches of an install live in its selection payload alone. A record that never had
        // one gets it built from its applied patch rows, its sources known by uid and version only
        val legacy = linkedMapOf<String, LinkedHashMap<Int, SelectionPayload.BundleSelection>>()
        db.query(
            "SELECT a.package_name, a.bundle, a.patch_name, a.bundle_version FROM applied_patch a" +
                    " JOIN installed_app i ON i.current_package_name = a.package_name" +
                    " WHERE i.selection_payload IS NULL"
        ).use { rows ->
            while (rows.moveToNext()) {
                val bundles = legacy.getOrPut(rows.getString(0)) { linkedMapOf() }
                val uid = rows.getInt(1)
                val version = if (rows.isNull(3)) null else rows.getString(3)
                val known = bundles[uid] ?: SelectionPayload.BundleSelection(uid, emptyList(), bundleVersion = version)
                bundles[uid] = known.copy(patches = known.patches + rows.getString(2))
            }
        }
        val converters = Converters()
        legacy.forEach { (packageName, bundles) ->
            db.execSQL(
                "UPDATE installed_app SET selection_payload = ? WHERE current_package_name = ?",
                arrayOf(converters.selectionPayloadToString(SelectionPayload(bundles.values.toList())), packageName)
            )
        }
        db.execSQL("DROP TABLE applied_patch")
    }
}

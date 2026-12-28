# Automatic JSON backups

Automatic backups (including **Back up now**) write lightweight `.eta-backup.json` files using the same data export as manual JSON backup. Previous `full` preferences are ignored without resetting the enabled state, interval, directory, or retention count. The next eligible run after a legacy ZIP backup writes JSON even if the data fingerprint is unchanged. Retention and incomplete-file cleanup act only on automatically named JSON files and their JSON `.part` files. The recent automatic backup display lists only existing automatic JSON files.

Old `.eta-fullbackup.zip` files are not supported for import and are neither rewritten nor removed. Manual JSON import and export and Skills/Subagent extension backups are unchanged.

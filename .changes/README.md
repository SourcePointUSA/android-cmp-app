# Changesets

Each notable change to the SDK is recorded as one small markdown file in this directory, so the implementation history of the Didomi integration is kept in release-notes style. Client-facing documentation lives in [MIGRATION.md](../MIGRATION.md); implementation notes that are not changes live in [docs/didomi-integration-internals.md](../docs/didomi-integration-internals.md).

## Format

One file per change, named `<random10>_<yyyymmdd-HHMMSS>.md` (10 random alphanumeric characters, then the creation date and time):

```markdown
---
'com.sourcepoint.cmplibrary:cmplibrary': minor
---

One paragraph describing the change, written for release notes.
```

- The front matter has one line: the package (`com.sourcepoint.cmplibrary:cmplibrary`, the published coordinates of the `cmplibrary` module) and the version bump type: `major` (breaking API change), `minor` (new behaviour or feature) or `patch` (fix).
- The body is a single paragraph that says what changed and what it means for clients. Class names and mechanisms can be included when they help maintainers, as long as it still reads as a release note.
- The file format is the same one used by the Didomi Android SDK (`.changes/*.md` and `scripts/add_to_changelog.sh`).

## Adding a changeset

Run, from the repository root:

```bash
scripts/add_to_changelog.sh
```

It asks for the bump type and the description and creates the file. Commit it together with the change it describes. Update [MIGRATION.md](../MIGRATION.md) too when the change is visible to clients.

## Status

Nothing consumes these files yet. The release notes are still taken from `cmplibrary/release_note.txt` (see `changeLogConfig` in `cmplibrary/build.gradle.kts` and `.github/workflows/release-sdk.yml`), and `CHANGELOG.md` is generated from it. The changesets are not removed on release.

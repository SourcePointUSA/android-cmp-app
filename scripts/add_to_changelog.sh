#!/bin/bash

# Script to register a change that is meant to appear in the release notes.
# Usage: scripts/add_to_changelog.sh
# Creates a changeset file with a random name in the .changes directory.
# See .changes/README.md for the format.

BRANCH_NAME=$(git rev-parse --abbrev-ref HEAD)
PACKAGE_NAME="com.sourcepoint.cmplibrary:cmplibrary"

# Get user input for the changes
read -rp "Version bump type (major/minor/patch): " BUMP_TYPE
case "$BUMP_TYPE" in
  major|minor|patch) ;;
  *) echo "Error: the version bump type must be major, minor or patch"; exit 1 ;;
esac
read -rp "Describe the changes for branch '$BRANCH_NAME': " CHANGE_DESCRIPTION

# Create change file with random name and date
mkdir -p .changes
DATE_STAMP=$(date +"%Y%m%d-%H%M%S")
RANDOM_ID=$(LC_ALL=C tr -dc 'a-zA-Z0-9' < /dev/urandom | head -c 10)
FILENAME=".changes/${RANDOM_ID}_${DATE_STAMP}.md"

cat > "$FILENAME" <<EOL
---
'$PACKAGE_NAME': $BUMP_TYPE
---

$CHANGE_DESCRIPTION
EOL

# Verify file was created successfully
if [ ! -f "$FILENAME" ]; then
  echo "Error: Failed to create changeset file at: $FILENAME"
  exit 1
fi

echo "Changeset created at: $FILENAME"

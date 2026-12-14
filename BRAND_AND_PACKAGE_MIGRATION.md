# ForgeMate branding and Android package migration

## New product identity

- App name: **ForgeMate**
- AI environment: **ForgeMate AI**
- Android application ID: `com.forgemate.app`
- Kotlin/Android namespace: `dev.graft.app` (intentionally retained)

The application ID is the package identifier used by Android for installation, app data isolation, Play distribution, and update identity. The source namespace is intentionally unchanged so this branding update does not require a risky move of the entire Kotlin source tree or generated `R` references.

## Important upgrade behavior

Because the application ID changed from `com.repomaster.app` to `com.forgemate.app`, Android treats ForgeMate as a separate application. It cannot update an installed RepoMaster build in place. Existing RepoMaster app-private data, encrypted provider credentials, local database records, and app-private repository directories are not automatically migrated. Back up or export repositories and settings before installing this build. Re-add API keys and GitHub credentials in ForgeMate.

The existing `.RepoMaster` public storage directory and `graft://` deep-link scheme are deliberately retained for compatibility with repositories and existing external links. The internal Kotlin namespace is also retained.

## Visual updates

- Rebranded the AI workspace header, assistant identity, share labels, settings identity, and onboarding text.
- Reworked the empty AI chat state into a task-oriented coding-agent landing screen.
- Improved suggestion cards, hierarchy, spacing, and project/provider status visibility.
- Updated the app label and build artifact names to ForgeMate.
- Preserved the existing navigation, chat history, tool execution, repository workspace, GitHub integration, and provider architecture.

## Build note

The source archive does not include `gradle-wrapper.jar`, and no system Gradle executable is available in the editing environment. Run the project through Android Studio or the existing GitHub Actions workflow to perform the authoritative Kotlin/Android build and tests.

# ForgeMate

**Your Git repositories, in your pocket.**

ForgeMate is a Git client for Android with GitHub tools built in. Clone a project, edit code, review changes, commit, push and check your builds, all from your phone.

Built with **Kotlin**, **Jetpack Compose** and **JGit**.

Android application ID: `com.forgemate.app`. The internal Kotlin namespace remains `dev.graft.app` to preserve the existing source layout.

---

## Why ForgeMate?

- **Real Git on your device.** Cloned repositories live on your phone, so you can edit and commit offline.
- **Look before you clone.** Browse a GitHub repository's code, README and releases online.
- **The whole workflow in one app.** Go from a code change to a pushed commit and a downloaded APK.
- **Comfortable to use.** A dark-first design with true black surfaces and a floating bottom bar.

## See it in action

All screenshots are stored in `docs/screenshots/`. Replace the images while keeping their file names to update this gallery.

<table>
  <tr>
    <td align="center" width="33%"><img src="docs/screenshots/01-repos.jpg" alt="Repositories screen" width="260"><br><b>Repositories</b><br>Manage, search, sort and sync projects</td>
    <td align="center" width="33%"><img src="docs/screenshots/02-browser.jpg" alt="GitHub browser screen" width="260"><br><b>GitHub Browser</b><br>Explore repositories online before cloning</td>
    <td align="center" width="33%"><img src="docs/screenshots/03-overview.jpg" alt="Repository overview in light theme" width="260"><br><b>Repository Overview</b><br>View repository status and Git operations</td>
  </tr>
  <tr>
    <td align="center" width="33%"><img src="docs/screenshots/04-changes.jpg" alt="Changes screen" width="260"><br><b>Changes</b><br>Stage, review, commit and push</td>
    <td align="center" width="33%"><img src="docs/screenshots/05-diff.jpg" alt="Diff screen in light theme" width="260"><br><b>Diff — Light Theme</b><br>Review code changes in light mode</td>
    <td align="center" width="33%"><img src="docs/screenshots/05-diffs.jpg" alt="Diff screen in dark theme" width="260"><br><b>Diff — Dark Theme</b><br>Review code changes in dark mode</td>
  </tr>
  <tr>
    <td align="center" width="33%"><img src="docs/screenshots/06-editor.jpg" alt="Code editor screen" width="260"><br><b>Code Editor</b><br>Edit files directly on your phone</td>
    <td align="center" width="33%"><img src="docs/screenshots/07-console.jpg" alt="Console screen" width="260"><br><b>Console</b><br>Run Git, shell and cloud commands</td>
    <td align="center" width="33%"><img src="docs/screenshots/08-actions.jpg" alt="GitHub Actions screen" width="260"><br><b>GitHub Actions</b><br>Monitor workflows and build artifacts</td>
  </tr>
  <tr>
    <td align="center" width="33%"><img src="docs/screenshots/09-tools.jpg" alt="Repository tools screen" width="260"><br><b>Repository Tools</b><br>Access branches, tags, stashes and more</td>
    <td align="center" width="33%"><img src="docs/screenshots/overview.jpg" alt="Repository overview in dark theme" width="260"><br><b>Overview — Dark Theme</b><br>Repository status in the dark appearance</td>
    <td align="center" width="33%"><img src="docs/screenshots/explore.jpg" alt="Explore screen" width="260"><br><b>Explore</b><br>Discover and browse GitHub projects</td>
  </tr>
  <tr>
    <td align="center" width="33%"><img src="docs/screenshots/editor.jpg" alt="Editor screen additional screenshot" width="260"><br><b>Editor</b><br>Additional editor appearance</td>
    <td align="center" width="33%"><img src="docs/screenshots/settings.jpg" alt="Settings screen" width="260"><br><b>Settings</b><br>Configure Git identity, credentials and app preferences</td>
    <td align="center" width="33%"><img src="docs/screenshots/theme.jpg" alt="Theme screen" width="260"><br><b>Theme</b><br>Personalize the app's appearance</td>
  </tr>
</table>

---

## What can you do?

| I want to… | Go to |
|---|---|
| Add a project | **Repos → Add repo** |
| Explore GitHub | **Discover** |
| Edit code | Open a repo → **Files** |
| Commit and push | Open a repo → **Changes** |
| See past work | Open a repo → **History** |
| Manage branches, tags and stashes | Open a repo → **Tools** |
| Check builds | **Tools → Actions** |
| Type Git commands | **Tools → Console** |

---

## Features

### Your repositories

- Clone from a URL, or create a new local repository with an optional README and first commit
- Pick a branch, or download only the latest commit for a smaller clone
- Search your list and sort by recent activity, name or number of changes
- Pin favourite repositories to the top
- **Fetch all**, or **Pull all** clean repositories at once
- Open a repository in the browser or copy its clone URL
- Remove a repository from the app, delete its local files, or delete it on GitHub

### Discover and browse GitHub

- Search GitHub repositories, or list your own
- Tap a repository card to browse it **without cloning**:
  - **Code:** folders and text files with line numbers
  - **README:** formatted Markdown
  - **Releases:** the 20 most recent
- Star or unstar a repository
- Clone it with one tap
- Create a public or private repository on GitHub
- Delete your own repositories from GitHub

### Overview

- See the current branch, remote and local path
- Check uncommitted changes and how far you are ahead or behind
- Fetch, pull or push with live progress
- Review recent commits and background sync activity

### Changes and commits

- Stage and unstage files, one by one or all together
- Read the diff before you commit, or discard unwanted changes
- Get a suggested commit message based on your changes
- Set a commit template with a prefix, scope and footer
- Commit, amend the last commit, or **Stage All + Commit + Push**
- Cherry-pick a commit
- Force pull, force push or hard reset, each behind a confirmation

### History, diffs and blame

- Browse the commit history and copy commit IDs
- View diffs in **Unified** or **Split** (side-by-side) mode
- Wrap long lines, collapse files and copy the full diff
- Use **Blame** to see who last changed each line

### Branches, tags, stashes and remotes

- Create, switch, rename, merge and delete branches
- Create lightweight or annotated tags, and delete them
- Stash unfinished work, then apply or drop it
- Add, edit and remove remotes

### Conflict resolution

- Choose **Use Ours** or **Use Theirs**, or edit the file yourself
- Mark files as resolved, then continue or abort the merge

### Files and code editor

- Browse a file tree with hidden files and compact folders
- Create, import, rename and delete files and folders
- Find files by name, or search file contents in one or all repositories
- Edit with syntax highlighting for Kotlin, Java, JavaScript and other C-style languages, Python, XML/HTML, JSON, YAML, Markdown, shell and properties files
- Find and replace, go to line, duplicate, indent and toggle comments
- Adjust word wrap, line numbers and text size
- Preview Markdown
- **Save, commit & push** straight from the editor
- Edit `.gitignore` patterns

### Console

One prompt for your commands:

- **Git commands** such as `status`, `log`, `diff`, `rebase`, `cherry-pick`, `reflog` and `stash`
- **Basic shell commands** available on your device, such as `ls`, `grep` and `find`
- **Cloud commands** such as `npm test` or `cargo fmt --all`, run on GitHub Actions
- **Release drafts:** type `release` to prepare a tag message from commits since your last tag

To set up cloud commands, type `cloud setup`, then commit and push the new workflow to your default branch. Cloud runs use your GitHub Actions minutes and only see **pushed** work. Commands that change files can commit and push those changes; use `cloud --no-commit <command>` to check only.

### GitHub Actions, pull requests and APKs

- View workflow runs, jobs and logs
- Re-run all or failed jobs, or cancel a run
- Add ready-made workflows: remote runner, Rust CI, Android CI, Android release, lint check and pull request verification
- View open, merged and closed pull requests, and open them on GitHub
- Download APKs from builds, install them and manage your downloads

### Transfers and background sync

- Follow clone, pull, fetch and push progress
- Cancel running transfers or retry failed ones
- Get notified when transfers finish
- Schedule background fetching, from every 15 minutes (Android may delay it)
- Optionally **auto-commit and push** selected repositories

> **Note:** Auto-commit stages every change in a selected repository. Enable it only where that is what you want.

### AI coding agent

- Chat with configured AI providers using your own API credentials (BYOK)
- Work with the selected project through repository-aware file and Git tools
- Use Auto, Plan-first and Ask-only agent modes
- Review tool activity, file changes and checkpoints in the existing chat interface
- Connect GitHub tools for pull requests, Actions workflows and release management
- OpenAI's official API host uses the native Responses API; other compatible providers retain their existing Chat Completions transport
- Provider credentials are stored encrypted on the device using Android Keystore-backed encryption

To configure OpenAI, open **Settings → AI Providers**, add the **OpenAI** preset, enter an API key from https://platform.openai.com/api-keys, fetch available models, and select one. API usage is billed separately from ChatGPT subscriptions. See [OpenAI Responses integration](OPENAI_RESPONSES_INTEGRATION.md) for transport details and data-handling notes.

### Make it yours

- System, light or dark theme
- Color palettes, custom hex colors and wallpaper-based color on Android 12+
- Three editor text sizes
- Your own Git name and email
- App storage or a public folder for new clones

---

## Get started

1. **Install** ForgeMate on Android 7.0 or newer.
2. **Set your Git identity** in **Settings → Git identity**.
3. **Add a credential** in **Settings → Credentials**, using your GitHub username and a Personal Access Token.
4. **Add a repository** from **Repos** or **Discover**.
5. **Edit, commit and push.**

Public repositories can be cloned without a credential.

### Token permissions

Grant only what you need. For a classic GitHub token:

| Scope | Used for |
|---|---|
| `repo` | Private repositories, pushing and repository tools |
| `workflow` | Adding or changing workflows, and cloud commands |
| `delete_repo` | Deleting repositories on GitHub |

Saved tokens are encrypted with a key held in the Android Keystore.

### App permissions

| Permission | Why |
|---|---|
| Internet and network state | Reach GitHub and your Git remotes |
| Notifications and foreground service | Show and continue transfers |
| Storage / All files access | Only needed for public folder storage |
| Install unknown apps | Install APKs you download from your builds |

Install APKs only from repositories you trust.

---

## Build from source

**With GitHub Actions:** push the project to GitHub, open **Actions → Build**, and download `graft-debug-apk` after a successful run.

**With Android Studio:** open the project in a version that supports Android Gradle Plugin 9.1, using JDK 17 or newer. If `debug.keystore` is missing, create it in the project root:

```bash
keytool -genkeypair -keystore debug.keystore -storepass android -keypass android \
  -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
  -dname "CN=Android Debug"
```

Then run the `app` configuration.

---

## Credits

ForgeMate retains the original Graft-based code architecture. Its black theme, floating navigation and online browsing are inspired by OctoGit by akosdevhu.

ForgeMate is not affiliated with or endorsed by GitHub.

Credits to Willykez the Developer who give his time to make the easiest way to maintain and manipulate your repositories.

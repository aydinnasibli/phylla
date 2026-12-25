# Phylla's server

Accounts, friends and reading together, on [Supabase](https://supabase.com). It holds names, who is friends with whom, the titles and progress people choose to share, and highlights in books read together with the comments on them (and notes left there by earlier versions of the apps). Never book files. Reading needs none of it: with `shared/assets/server.json` left empty, the apps hide the friends features.

## Setting it up

1. Make a project at supabase.com (pick a region near your readers).
2. **SQL Editor:** run each file in `supabase/migrations/`, in order.
3. **Authentication → Sign In / Providers → Email:** keep *Confirm email* on, and set the minimum password length to 8, as the apps ask.
4. **Authentication → SMTP Settings:** add an email service. Until then Supabase only writes to your own team, a couple of times an hour.
5. **Authentication → Email Templates:** the apps ask for a code, so put `{{ .Token }}` in place of the link in "Confirm sign up" and "Reset password", for example `<p>Your Phylla code: <b>{{ .Token }}</b></p>`.
6. **Google:** in [Google Cloud](https://console.cloud.google.com/auth/clients), make three OAuth clients: *Web*, *iOS* (bundle id `com.aydinnasibli.phylla`) and *Android* (package `com.aydinnasibli.phylla`, with the SHA-1 of `signing/release.keystore`; another client for a debug build's). In Supabase, **Authentication → Sign In / Providers → Google**: turn it on, and put the web and iOS client ids in Client IDs, the web one first, with a comma between. Then put the web one in `googleWeb` and the iOS one in `googleIos` in `shared/assets/server.json`. Client ids are public; the web client's secret is not.
7. **Apple** (iPhone, needs a paid Apple developer account): add the *Sign in with Apple* capability to the Phylla target in Xcode, turn on **Providers → Apple** with `com.aydinnasibli.phylla` in Client IDs (no secret needed), and set `apple` to `true` in `server.json`.
8. **Settings → API Keys:** put the project's URL and *publishable* key in `shared/assets/server.json`. Both are public. The *secret* key goes nowhere in this repository.

`invitePage` in `server.json` is the address of `site/i/` once it's online (for example `https://example.com/i/`). Left empty, invitations carry only their code. The Google and Apple buttons show only when their lines in `server.json` are filled in; a username or email with a password always works.

## How it keeps things private

- The tables are in the `phylla` schema, which the API doesn't serve. The apps can only call the functions in `public`, which, but for two, are only open to people signed in.
- Two functions are open before signing in: whether a username is free, and `sign_in_email`, which tells a username's email only to someone with its password, and stops after 10 wrong tries in 15 minutes.
- Each function works out what the person asking may see. Friends see a shelf only while its owner shares it.
- A note or highlight further on than you have read is sent without its text or passage, so nothing on the phone can spoil it.
- Highlights leave the phone only for books read together, only ones made since joining, and only while their owner shares them there. A highlight’s own note (“Only you see this”) is never sent.
- A comment or reaction is only for a highlight its writer can see, and is shown to the others once they have read that far. It goes with the highlight: deleted when that is, when its owner stops sharing, and when its writer leaves the reading.
- Someone unfriended or blocked is out of the books you started, and the other way round. A block hides each from the other everywhere.
- Deleting the account deletes everything under it.

Reports people send are in `phylla.reports`, for you to read in the dashboard (Table Editor, schema `phylla`).

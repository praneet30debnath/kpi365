# KPI365 bug list

Every bug and rough edge found so far, and whether it is fixed. Add new ones at the bottom of the right table. When one is fixed, change its status to **Fixed**.

## Found while testing the live site

| Bug | Status |
|---|---|
| Companies table spilled past its panel's rounded edge on phones | Fixed |
| Companies on phones: status badge cut to "Act…" and the Add Admin / Suspend buttons off-screen | Fixed |
| "Invite sent" message after creating a company, though email is off and nothing is sent | Fixed |
| A cycle could not have its ratings due after the review period ends (e.g. rate Q1 in April) | Fixed |
| Cycle form said "Starts / Ends", which read as the end of the work period, not of the whole review | Fixed |
| Key instructions used `openssl genrsa`, whose key format the API cannot read | Fixed |
| An Admin cannot exclude their own review when nobody rates them, so the cycle can never close | To fix |
| My team says "Nobody reports to you" before any cycle is open, which looks like the manager link is broken | To fix |
| Admins land on My reviews after sign-in, which is mostly empty for them | To fix |
| Review cycles list on phones: the cycle name doesn't look tappable and the Status column is cut off | To fix |
| Cycle page on phones: the ⋯ actions on each review are off-screen to the right | To fix |
| Template editor on phones: the bottom bar (total, Save KPIs, Publish) takes too much of the screen | To fix |
| Published template on phones: bands and weight columns are cut off | To fix |
| Empty template list on phones draws an empty table with a cut-off header | To fix |
| "Try a score" on phones: a long KPI name pushes its score meter onto its own line | To fix |
| Railway logs show "Picked up JDK_JAVA_OPTIONS" in red, which looks like an error | To fix |
| Railway logs show an "Unrecognized configuration property" warning at every start | To fix |
| The API redeploys on every push, even web-app-only changes (set Railway Watch Paths to `backend/**`) | To fix |
| Emails are not sent; invite and reset links must be copied from the Railway logs | To fix |
| Review page on phones: the "Submit for approval" button text is cut off | To fix |
| While targets are being set, the review page already shows the Actual boxes and Submit, inviting results too early | To fix |
| Submit for approval is enabled before any KPI has a mark, and only errors after tapping | To fix |
| The manager can't see that a reportee acknowledged their targets (not on the review, not in My team, no notification) | To fix |

## Reviews and workflow (API)

| Bug | Status |
|---|---|
| "Targets acknowledged" is not cleared when the targets change afterwards | To fix |
| Two overlapping CSV uploads can occasionally fail with a server error | To fix |
| When an approver is deactivated, the moved step can put a higher manager before a lower one | To fix |
| Deactivating someone can rarely fail with an error if their review changes at the same moment | To fix |
| `rowVersion` accepts non-whole numbers such as 1.9 | To fix |
| A comment sent as something other than text silently clears the comment | To fix |
| Team and Admin review lists get slow at several hundred employees (several queries per review) | To fix |
| An invalid `?state=` or `?cycleId=` returns 404 instead of a clear 400 | To fix |

## Web app

| Bug | Status |
|---|---|
| A CSV upload can be sent again after it succeeded | To fix |
| Admins who rated or approved a review still see the Decide form on its dispute | To fix |
| Some inputs are offered after a deadline when the server will refuse them (targets after lock, challenge after the window) | To fix |
| On the review page, a very tall side panel can push its buttons off-screen | To fix |
| My team shows "Hidden until approved" for approver rows where the score is just not set yet | To fix |
| Pages are blank while they load, instead of showing a loader | To fix |
| Network errors show the browser's raw "Failed to fetch" | To fix |
| After signing out, the next person to sign in on that browser lands on the previous person's last page | To fix |
| The skip-level comment box says only HR sees it, but the employee and rater see it too | To fix |

## Deployment and security

| Bug | Status |
|---|---|
| The Railway address can be called directly, where the client address can be forged; the per-address sign-in limit is weaker there (per-email still holds) | To fix |
| Anyone who knows an email can lock that person's sign-in for 15 minutes with 10 wrong passwords | To fix |
| "Too many attempts" has no Retry-After header | To fix |
| No Content-Security-Policy header on the web app | To fix |
| The Railway health page is public and shows database names | To fix |
| The smoke test's sign-in check cannot run against localhost (the cookie is Secure) | To fix |
| The generated `backend/src/main/docker` Dockerfiles no longer build with the new `.dockerignore` | To fix |

## Earlier code-review leftovers

| Bug | Status |
|---|---|
| Non-breaking spaces are not stripped from emails | To fix |
| A non-true/false `isAdmin` value is quietly treated as false | To fix |
| Two refreshes at the very same moment on the server can both succeed | To fix |
| CSV import from Windows-1252 files can mis-read characters and report the wrong row numbers | To fix |
| Sign-in takes measurably different time for invited or deactivated accounts | To fix |
| The API's database login can still change or delete audit rows | To fix |
| An Admin can be granted to a deactivated user | To fix |
| The platform owner's email and a company user's email can be the same | To fix |
| Endpoints without a security annotation are not denied by default | To fix |
| Failed emails are retried every 30 seconds with no growing delay | To fix |
| Score preview: a huge number like 1e400 gives a server error, and a rating like 3.7 is cut to 3 | To fix |
| Extra spaces or a "\|" in role or department names can confuse template matching | To fix |
| Score preview shows "1000%" when the actual is 0 for a lower-is-better KPI | To fix |
| Archiving a template doesn't bump its version | To fix |
| The template coverage list counts invited people as well as active ones | To fix |

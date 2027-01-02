# Security

How the API decides who gets in and what they may do, and what it trusts. Each part names the code that does it and the test that proves it. The rules in one place are in `config/SecurityConfig.java`.

## Who gets in

```mermaid
flowchart TD
  G[Google sign-in] --> V{Email verified<br/>by Google?}
  V -->|no| X["signed out again,<br/>sent to /?error=email-not-verified"]
  V -->|yes| U[User found by Google's id,<br/>or created with a code]
  U --> S{Status?}
  S -->|MEMBER| R["/room"]
  S -->|NONE, PENDING, DECLINED| Q["/request-access"]
  Q -->|POST /api/access-requests| P[PENDING]
  P -->|an admin approves| M[MEMBER]
  P -->|an admin declines| D[DECLINED: may ask again]
  M -->|an admin removes them| N[NONE, signed out everywhere]
```

Xovê is invite-only: anyone with a Google account can sign in and ask, but only members reach the room.

## Signing in with Google

- **OpenID Connect through Spring Security** (`oauth2Login`): the `state` parameter, PKCE and a new session id after sign-in come from the framework, not from this code. Every URL is under `/api` (`/api/oauth2/authorization/google`, `/api/login/oauth2/code/google`), so the proxy sends them to the API: `AuthTest.loginStartsAtGoogleWithOurCallback`.
- **Only verified emails.** An account whose email Google hasn't verified is signed out again and sent back to `/?error=email-not-verified` (`LoginSuccessHandler`). `LoginSuccessHandlerTest.unverifiedEmailsAreTurnedAway` checks where it's sent.
- **A person is Google's id.** The user is found by Google's `sub` (`google_subject`), which never changes. A new account takes Google's name once and gets its code; signing in again never changes the name, which is the person's own. `AuthTest.signingInAgainKeepsAChosenName`, `aNewAccountStartsWithGooglesNameOrMember`. A Google account the API doesn't know yet is matched by email instead (see [Known trust boundaries](#known-trust-boundaries)).
- After sign-in, members go to `/room` and everyone else to `/request-access`. `LoginSuccessHandlerTest.membersGoToTheRoom`, `nonMembersGoToRequestAccess`.
- **Google's window.** The web app opens the sign-in in a small window, starting it with `next=signed-in`. A filter in the security chain keeps that in the session before Spring sends the browser to Google (`SignInReturn`), and the sign-in then comes back to `/signed-in` (a failure to `/signed-in?error=<code>`), the web app's page that tells the page underneath and closes the window. Only that one fixed value is taken: the way back is never an address from the request. Without it, the addresses are the ones above, so an older web app works as before. `SignInReturnTest`; `AuthTest.aSignInStartedForTheWindowRemembersItsWayBack`; `LoginSuccessHandlerTest.theWindowComesBackToSignedIn`, `theWindowHearsOfAnUnverifiedEmail`; `AuthTest.aFailedSignInFromTheWindowComesBackToSignedInWithItsError`, `aFailedSignInInTheTabComesBackHomeWithItsError`.
- **"Use another account"** starts a sign-in with `choose=1` while the person is still signed in (the web app signs them out only if no other account is picked), which adds `prompt=select_account` to the request to Google (`AccountChooserResolver`): Google shows its account chooser instead of signing straight back into the account it knows. An ordinary sign-in doesn't ask. `AuthTest.useAnotherAccountAsksGoogleForItsAccountChooser`, `anOrdinarySignInLetsGoogleSignStraightIn`.
- **"Is this you?"** The session keeps a mark (`ConfirmMark`): set after a Google sign-in of an account that already existed (`UserService.knows`, by Google's id or email), and when a browser still signed in comes back 3 days or more after its last visit (each `GET /api/me` is a visit); `/api/me` sends it as `confirm`, and the web app shows "Is this you?" before going in. `POST /api/me/confirm` ("Continue as …") clears it. It isn't a lock: anyone at the computer can press Continue. It shows whose account it is, on a shared computer; signing out is what ends a session. `ConfirmMarkTest`; `LoginSuccessHandlerTest.anAccountThatExistedIsAskedIsThisYou`, `aNewAccountIsNotAsked`; `AuthTest.meSaysWhenIsThisYouComesFirstAndContinueClearsIt`.
- **Set up your profile.** `users.set_up_at` says when a member finished the first step; `/api/me` sends `setUp: true` to a member whose `set_up_at` is empty (people from before it were marked done by the migration, so only new members get it). `POST /api/me/set-up` with `{ name }` is for members only (`CurrentUser.member`): it saves the name under the profile's rules, without keeping Google's name as a previous name and without counting toward the 3 renames in 30 minutes, then fills `set_up_at`; a second call answers 409, so that free rename can't be used again. `SetUpTest`.

## Signing in to the desktop app

Google refuses to sign people in inside an app's window, so the app does it in the person's browser and gets a session of its own. The browser is left as it was: whoever is signed in to the web there stays, and nobody else is.

```mermaid
sequenceDiagram
  participant A as Desktop app
  participant B as Browser
  participant X as API
  participant G as Google
  A->>A: makes a secret, and its SHA-256: the challenge
  A->>B: opens /api/oauth2/authorization/google?next=app&challenge=…
  B->>X: starts
  X->>B: a cookie for this sign-in only, and off to Google
  B->>G: the person signs in
  G->>B: back to /api/login/oauth2/code/google
  B->>X: Google's answer
  X->>B: a page with the link xove://signed-in?code=…
  B->>A: opens the link
  A->>X: POST /api/auth/app/session: the code and the secret
  X->>A: the app's own session
```

- **It has its own filter chain** (`AppSignInSecurityConfig`), before the web's. The start is told by `next=app`, and Google's answer by its `state`, which starts with `app-`. That chain never changes who is signed in to the browser, its session's id or its CSRF cookie. `AppSignInFlowTest.whoeverIsSignedInToTheWebStays`, `aFailedSignInLeavesTheWebAsItWas`, `theAppGetsItsOwnSessionAndTheBrowserNone`.
- **A sign-in under way** is a session of its own (`PendingSignIns`), found by the cookie `XOVE_APP_SIGN_IN` for up to 10 minutes at Google: `aPersonMayTakeTheirTimeAtGoogle`. The code's minute counts from the way back. It signs nobody in, even with someone in it: `aSignInUnderWayIsNobodysSession`. Only the browser that started can finish: `anotherBrowserCantFinishIt`.
- **The code** is 32 random bytes, of which only the SHA-256 is kept (`app_sign_ins`). It works once, for a minute, and only with the secret behind the challenge. Any try takes its row out first, in one step, so of two at once only one gets it, and a wrong secret ends it: `AppSignInsTest`. A program that catches the link has a code it can't use. Everything that doesn't work gets the same answer: `everyCodeThatDoesntWorkGetsTheSameAnswer`.
- **The way back is fixed.** The link's name is a setting (`XOVE_APP_LINK`), never part of the request, so nobody can have the code sent somewhere else.
- **The page** (`AppSignInPage`, drawn by `AppPage`) has the look of the app's first screens, says how it went and opens the app, for a success (`code=`) and for a failure (`error=login-failed` or `email-not-verified`). It's the answer to Google's way back itself, so the code is never in an address. It isn't stored, loads nothing, runs only its own script (the policy names it by a value new each time) and can't be inside another page: `thePageIsNeverKeptAndLoadsNothingFromElsewhere`. Every word and link it's given is escaped as it's written: `whatThePageSaysIsNeverReadAsHtml`. Once drawn, it changes the tab's address to Xovê's site, so a reload doesn't ask for Google's answer twice.
- **The links people send** (`/i/<code>`, `/r/<code>`, `LinkController`) use the same page, for anyone. A code is never looked up there, so nobody can try codes with it, and what isn't written like a code never goes into the page: `thePageIsTheSameForACodeThatExistsAndOneThatDoesnt`, `whatIsntACodeIsNeverInThePageAndOpensNothing`.
- **The trade has no CSRF token.** It's called signed out, so what stops another site from sending it from a person's browser, to sign them in as someone else, is that it takes only JSON: a browser asks first before sending that to another site, and the API never says yes. Anything else gets 415: `onlyJsonIsTaken`. After 10 failed tries in a minute from the same address, that address waits (`AppTradeLimit`). The address is the one Cloudflare sends along (`CF-Connecting-IP`): the request's own would be Cloudflare's, shared by many people.
- **The app's session is an ordinary one,** with the same person and rights inside. Signing out of one leaves the other; removing a member ends both, and a code under way: `signingOutOfTheAppLeavesTheBrowserIn`, `removingAMemberEndsTheirAppTheirBrowserAndACodeUnderWay`.
- **"Is this you?"** is asked right after signing in to an account that existed, as on the web. Then, while the app's event stream is open, its last visit is renewed every hour (`AppVisits`), so only an app that was closed for 3 days is asked again: `anAppThatClosedIsNoLongerThere`. A browser's open tab doesn't count: `anAppLeftOpenIsNeverBackAfterDaysAwayAndABrowserIs`.

## Sessions

- **Kept in PostgreSQL** (Spring Session JDBC), so they survive restarts and can be ended from the server. The browser holds only an id.
- **The cookie** `XOVE_SESSION` is `HttpOnly` (scripts can't read it), `Secure` (HTTPS only) and `SameSite=Lax` (not sent on requests started by other sites, except plain navigation). A session lasts 30 days after its last use, on the server and in the browser alike: the cookie has the same 30-day lifetime (`application.yml`), so it survives a browser restart, and every request that comes with a valid session gets it written again, same id, 30 more days (`SessionCookieRenewal`, right after Spring Session's own filter, which writes it only when a session starts or changes its id). An ended or unknown session gets nothing. `SessionCookieTest`, on a running server: `aNewSessionsCookieLasts30DaysAndKeepsItsProtections`, `eachVisitRenewsTheSameSessionFor30Days`, `noSessionOrAnUnknownOneGetsNoCookie`.
- **Logging out** (`POST /api/auth/logout`) ends the session, clears the cookie and answers 204; it needs the CSRF token like any change. The clearing comes after the renewal in the same answer, so the browser drops the cookie. `AuthTest.logoutRequiresCsrfToken`, `SessionCookieTest.signingOutClearsTheCookieAndEndsTheSession`.
- **Removing a member** sets them back to `NONE` and deletes every session of theirs, so they're signed out on every device at once (`AccessService.removeMember`). `AccessFlowTest.removingAMemberRevokesAccessAndSignsThemOut`.
- **An API answers 401**, it never redirects to a login page: the web app decides what to show. `AuthTest.meRequiresLogin`.

## CSRF

A forged request from another site would carry the session cookie, so every request that changes something must also prove it comes from Xovê's own page:

- the API sets a readable `XSRF-TOKEN` cookie (on `GET /api/me`, among others); `CsrfCookieTest.meSetsTheXsrfCookieForTheFrontend`;
- the web app copies it into an `X-XSRF-TOKEN` header on every `POST`, `PUT` and `DELETE`; another site can't read the cookie, so it can't send the header;
- without it the API answers 403, signed in or not. `AccessFlowTest.requestingAccessNeedsCsrfToken`, `LiveKitControllerTest.withoutTheCsrfTokenItIsRejected`; signed out, on a running server, `ErrorStatusTest.aSignedOutChangeWithoutTheCsrfTokenGets403`. A refused request is forwarded to Spring's error page, and that forward is let through for everyone (`SecurityConfig`; asking for `/error` directly still needs sign-in), so the caller gets that 403 rather than a 401 for the error page itself.

This is Spring Security's setup for single-page apps (`csrf.spa()`). Two calls are exceptions: LiveKit's webhook, which has no session and proves itself with its signature ([below](#livekit-webhooks)), and the desktop app's trade, which proves itself with its secret ([above](#signing-in-to-the-desktop-app)).

## Access requests and admins

- **Asking:** a signed-in user who isn't a member sends a request with an optional message of up to 500 characters; asking again while one waits is refused (409), and so is a member asking (409). `AccessFlowTest.aNewUserCanRequestAccess`, `aSecondRequestWhileWaitingIsRejected`, `membersCannotRequestAccess`, `messagesOver500CharactersAreRejected`. The database also allows only one pending request per user ([Data model](data-model.md#what-the-database-guarantees-itself)).
- **Admins are a setting,** `ADMIN_EMAILS` (comma-separated). At sign-in, a verified email on that list gets the `ADMIN` role (`AdminAuthoritiesMapper`) and is always a member. `AdminAuthoritiesMapperTest.adminEmailsGetTheAdminRole`, `unverifiedEmailsNeverGetAdmin`; `AuthTest.adminEmailsBecomeMembers`.
- **Admin endpoints** (`/api/admin/**`) need that role, checked by the security config, and `AccessService` and `AdminRooms` check it again for each action. `AccessFlowTest.adminEndpointsNeedLogin`, `adminEndpointsRejectNonAdmins`, `AdminRoomsTest.onlyXovesAdminsMayAlsoOfARoomTheyArentIn`.
- **Deciding:** approving makes the user a member; declining keeps them out but lets them ask again; a request is decided once (409 after). `AccessFlowTest.approvingMakesTheUserAMember`, `decliningKeepsTheUserOutButLetsThemAskAgain`, `aRequestCanOnlyBeDecidedOnce`.
- **Admins can't be removed** from the admin page: they're taken out of `ADMIN_EMAILS`. `AccessFlowTest.adminsCannotBeRemoved`.

## Members only, checked on every request

Every member endpoint turns the signed-in account into the user on the server (`CurrentUser.member`) and answers 403 to anyone who isn't a member. "Me" is always the session's user: only a stream's own person can change or stop it, and only you change your profile (`/api/me/…`). `LiveKitControllerTest.nonMembersGet403`; `ProfileControllerTest.onlyYourOwnProfileChangesAndWithTheCsrfToken`.

## People are codes, never ids or emails

- **No id leaves the API.** Ids are random UUIDs, kept inside; every response, path and LiveKit identity names a person by their code, which is random too, so nothing tells how many people there are or who came first. `NoIdsLeaveTheApiTest` reads every answer a member and an admin get (the room, `/api/me`, profiles, the search, a profile save, entering the room, the LiveKit token, the admin lists) and finds no UUID and no id field.
- **No one's email reaches anyone else.** Only your own account (`/api/me`) and the admin pages hold emails; a person with no usable name is "Member", never their email, in the room and in LiveKit's token.
- **A code alone opens nothing.** Profiles, images and the search answer members only; a code that's no member's is "No one has this code" (404), the same as a code no one has. `ProfileControllerTest.anUnknownCodeOrANonMembersIsNoOne`, `onlyMembersReadProfiles`.
- **Codes can't be browsed.** The search takes a whole code (part of one finds no one) or a name from 2 characters, returns 20 at most, and allows 30 searches a minute per person (429 with `Retry-After` after that). `PeopleSearchTest`, `SearchLimitTest`.

## Profiles

- **Names and About** follow one set of rules (`NameRules`): 2 to 32 characters for a name and up to 160 for an About, counted as people see them (and at most 4 code points a character, what the database columns hold: an emoji such as 👩‍💻 is 3); any language, punctuation and emoji; never `<` or `>`, and never invisible or direction-changing characters, which could make one name look like another. A room's description follows them too, in one line of up to 80; only its owner and moderators write it, and only its members read it. `NameRulesTest`, `RoomsAccessTest.onlyItsMembersReadWhatARoomIsFor`.
- **At most 3 renames in any 30 minutes**, so a name can't be swapped back and forth to confuse people; the 4th gets 429 with when the next is allowed. Every rename is kept, so others see a person's last 5 names; hiding one hides it from everyone but admins, and doesn't give a rename back. `ProfileControllerTest.theFourthRenameIn30MinutesIsRefusedSayingWhen`, `aHiddenNameIsGoneForMembersAndShownToAdmins`, `hidingDoesNotGiveRenamesBack`.
- **Accounts on other networks** are a name and an optional link: `https` only (checked by the API and by the database), one per network, 8 at most. Nothing connects to those services. `ProfileControllerTest.accountsAreEightAtMostOnePerNetworkHttpsLinksOnly`.
- **Images** (`ImageCheck`): only a real PNG or JPEG, told from its bytes, not its name; up to 5 MB. Without a crop, exactly the size the page crops to (512 × 512, or 1500 × 500). With one, a photo of any size, kept as an **original**; its size is read from the header before anything is decoded: a header claiming over 400 megapixels is refused, one over 24 megapixels is read smaller (every n-th pixel), and the work on photos (decoding, redrawing, cutting) runs one at a time, so no image, and no number of them, can exhaust the memory. A photo is turned upright as its EXIF orientation says, as the browser shows it. Everything is drawn into a new file, so no metadata (a location, a camera), and nothing hidden after the image, is kept. The cut images are served to members only, with `X-Content-Type-Options: nosniff`, and cached privately. `ImageCheckTest`, `ImageEndpointsTest`.
- **Originals are their owner's only** (spec 0312): the list, the photos and their cuts answer only the person they belong to, under `/api/me`; anyone else's code is 404, as if it didn't exist. A crop is checked on the server (inside the photo, the kind's shape, at least 64 px). `ImageCropTest`, `ImageOriginalsTest.someoneElsesOriginalsAreNotFound`.
- **A profile saved at once** passes the same checks as each part on its own, and is saved in one transaction: refused anywhere, nothing of it stays, not even the photo. `WholeProfileTest`.
- **The rooms two people share** are only ever rooms the reader is in: none in common reads the same as someone with no rooms, and admins get no more. `SharedRoomsTest`.
- **Who's an admin of Xovê** shows on their profile, to members only: `admin: true`, never their email. `ProfileControllerTest.aProfileSaysWhoIsAnAdminAndNothingOfAnyoneElse`.
- **Comments** are members only, plain text under the same rules as an About (never markup or invisible characters), 1 to 500 characters. Only the author, the profile's owner or an admin deletes one (403 for anyone else); none is edited. Turned off, a profile's comments are hidden from everyone, its owner included, and none can be added (409). Each has its own random code, so no id leaves the API. `CommentControllerTest`, `NoIdsLeaveTheApiTest`.
- **No one changes another's profile**: every write to a profile is under `/api/me`; the only write under someone's `/api/people/{code}` is a comment. `ProfileEditsOnlyMineTest`.

## Rooms

- **What each role may do is one table in the code**, `RoomAction`, and the API checks it on every request. Its name, giving roles, handing it over and deleting it are its owner's; the rest of what can be changed in it is also its moderators'; everyone but the owner can leave. A role that isn't enough gets 403. `RoomActionTest`; `RoomsAccessTest` calls every address as every role, and fails when a new address isn't in it.
- **A room doesn't exist to someone who isn't in it**: every address, its picture included, answers 404 with the same words as for a code no room has. `RoomsAccessTest.outsideARoomItIsAsIfItDidNotExist`.
- **Always exactly one owner**, also with two requests at the same moment: each change locks the room and then reads who is in it. When an owner is removed from Xovê, the room goes to the moderator who has been in it the longest, or else the member; with nobody else in it, it's deleted. An admin of Xovê can only hand it to that same person, and only while it's still the one they were shown. Making a room and being removed take turns too, so nobody removed keeps one. `RoomOwnerTest`, `RoomsEventsTest`.
- **Who acts on whom is there too** (`RoomAction.mayActOn`): taking out of the room's members, muting, stopping streams, disconnecting, timing out and banning are the owner's on anyone and a moderator's on members, never on oneself. So nobody can do any of them to the owner, but an admin of Xovê who is a member of the room, who may stop streams and disconnect anyone. An admin who isn't in the room can do none of it there: the answers would say who is. `RoleTest`, `ModerationTest.nobodyActsOnThemselvesNorAModeratorOnTheOwnerOrAnotherOne`.
- **Nobody turns on anyone's microphone, sound, screen or camera.** The API only asks LiveKit to turn a track off, and who was stopped gets back the right to send, not a stream. `VideoRoomsTest.turnsOffOnlyAMicrophoneThatIsOnAndNeverTurnsAnythingOn`, `cutsOnlyTheseStreamsAndThenGivesBackTheRightToSend`.
- **Who was muted or stopped is told that a moderator did it, and not who;** nobody else is told. `ModeratedInRoomTest`.
- **A restricted room has no way around it:** every way in, a new stream and a new pass ask the database, LiveKit takes away the right to send, and who joins a closed room's video with an older pass is taken out. Going out and in, or a restart of the API, doesn't end it. `RestrictedRoomTest`, `AdminRoomsTest.nobodyNewComesInByAnyWayAndOnlyMembersReadWhy`.
- **Its reason is for the room's members and Xovê's admins.** Who stands outside gets what it is and until when. It's never logged nor sent through Kafka. `AdminRoomsTest`, `RestrictedRoomTest.theReasonIsNeverLoggedNorSentThroughKafka`.
- **An admin of Xovê sees of a room they aren't in** its name, picture, owner, restriction, who would own it next, and how many people and streams are in it, never who or what. `AdminRoomsTest.theListCountsAndNeverSaysWhoIsInside`.
- **What an admin of Xovê did is told as an admin's, never whose.** `RestrictedRoomTest.handedOverAndThenDeletedByAnAdminEveryoneHearsThatAnAdminDidItAndNotWho`, `ModerationTest.whatAnAdminMayNotByTheirRoleIsToldAsAnAdminsAndTheRestAsAModerators`.
- **A time-out holds whatever program they use:** LiveKit takes away their right to send anything, their new passes carry none, an older pass loses it on joining, and the API refuses their messages, reactions and streams. Leaving and coming back, or a restart of the API, doesn't end it; becoming a moderator or the owner does. `TimeOutFlowTest`, `ModerationTest.leavingForGoodAndComingBackDoesntLiftIt`, `becomingAModeratorOrTheOwnerEndsIt`.
- **A ban closes every way in:** the room's invites, its link, asking to join, a request still waiting, an invite sent with a request for access, and a pass to the video from before it. It lasts when its person is removed from Xovê and let in again. Unbanning brings back none of what they had. A moderator may unban, or end a time-out, whoever did it: `ModerationTest.aModeratorUndoesWhatTheOwnerOrAnotherModeratorDid`. `ModerationTest.aBanClosesEveryWayIn`, `askingForAccessWithAnInviteIsNoWayAroundABan`, `ModerationRaceTest`, `LiveKitWebhookControllerTest.whoIsBannedIsTakenOutOfTheVideoAtOnce`.
- **The reason for either is read only by its person and by the room's owner and moderators.** It's never in a log, and never goes through Kafka. `TimeOutFlowTest.whoIsBannedIsOutHearsWhyAndTheReasonGoesNowhereElse`.
- **What happened in a room is its members' alone, and only since they came in**: `GET /api/earlier` asks the database who is in which room each time, cuts a time live that began before they came in, and its event says only which room. Someone who leaves, is taken out, is banned or is removed from Xovê takes their own times along, by the database itself. Kept 14 days. `EarlierTest`.
- **What people do there is counted as totals only** (`Counting`): never with whom, who was watched, or a word of a message. Who watches whom is used as it happens, to add the time to both, and isn't written. The one thing kept with a room is on how many days someone was in it; it goes as they leave the room. The log never says anyone's numbers. `CountsTest.onlyTotalsAreKept`.
- **Nobody claims time that didn't pass.** The API measures what people do. For how long they talked is their app's word, and counts only within the time there was for it, once, however many say it at the same moment; never for a time they were out, timed out, or not allowed to speak. `WhatTheAppSaysTest`, `CountingTest.noOneTalksForLongerThanThereWasTimeNorThanTwoMinutes`.
- **Only who shares a room with someone now sees their numbers,** and they see their own. Anyone else gets an empty answer that doesn't say why, Xovê's admins too. It's asked of the database each time, so leaving the last room in common hides them both ways at once. No answer says in which room, with whom, or how many days. `StatisticsTest.onlyIAndWhoSharesARoomWithMeNowSeeThem`.
- **Someone taken out of Xovê loses it all at once,** in the same step: what wasn't written yet isn't written after. The invites and comments they left behind don't count for them again. `CountsTest.whoIsTakenOutOfXoveLosesItAllAtOnceAndStartsFromZero`, `StatisticsTest.whoWasTakenOutAndComesBackStartsFromZero`.
- **Names and pictures** follow a profile's own rules.

## LiveKit tokens

To join the video room, a browser needs a token the API signs (`LiveKitTokens`), a JWT signed with the secret the API shares with LiveKit (`HS256`). LiveKit checks the signature and the grants, and refuses anything else.

| The token says | So |
| --- | --- |
| Issued by the API's key, for the person's code as its identity, with their name (never their email) | LiveKit knows who it is; the same identity on another device replaces the first connection |
| One room only, this environment's (`LIVEKIT_ROOM`) | It can't join any other room |
| May publish only `screen_share`, `screen_share_audio`, `camera` and `microphone` | No data messages, no changing its own metadata. The web app sends the microphone only alongside a screen or a camera, by the sharer's choice ([known trust boundaries](#known-trust-boundaries)) |
| Valid from now for 1 hour | An old token stops working |

`LiveKitTokensTest.itOnlyAllowsJoiningOurRoomAndSharingAScreenACameraAndAVoice`, `itIsValidFromNowForTheConfiguredTime`, `aTokenSignedWithAnotherSecretDoesNotVerify`.

**Only someone with a seat gets one** (409 otherwise), so the video room can't hold more people than the seats. `LiveKitControllerTest.withoutASeatThereIsNoToken`. The secret never leaves the server: the browser gets only the signed token and LiveKit's address. A secret shorter than 32 characters counts as not set, and video stays off. `LiveKitTokensTest.aShortOrMissingSecretMeansNotConfigured`.

### The rooms people create

- **A pass to a room's video lasts 2 minutes**, only to connect, and only for that room. It takes being a member and having a seat, both asked at that moment. `InsideControllerTest.thePassIsForThatRoomsVideoAndLastsTwoMinutes`.
- **Without a seat, nobody stays in the video.** Whoever loses theirs, leaves for good, is taken out, or whose room is deleted, is taken out by the API; an old pass brings them in only until LiveKit says so, and they're out again seconds later. `LiveRoomsTest`, `LiveKitWebhookControllerTest.whoComesIntoARoomsVideoWithoutASeatIsTakenOut`.
- **Someone being taken out of a room can't slip in**: going in holds the room, as every change to who is in it does.
- **Who may speak is LiveKit's to enforce, as the API tells it** ([how](architecture.md#who-may-speak)): the room's owner chooses, a pass carries a microphone only for someone who may speak then, and whoever is connected gets their rights again when that changes. LiveKit goes by the pass someone connects with, so on every join the API says what they may do now: an older pass brings no voice back. `WhoSpeaksTest`, `RoomsAccessTest.onlyTheOwnerDecidesWhoSpeaks`.
- **The API's own calls** are signed for one room and last a minute (`LiveKitTokens.forServer`); that grant is never in anyone's pass. `VideoRoomsTest`.

### Ways into a room

- **An invite lets one person in, once**, however many use it at the same moment: whoever uses it holds the room first. `InviteRaceTest`.
- **It shows the room's name, its picture and who invites, and nothing else**: not even the room's code. The fixed link shows the first two, only while people can ask to join; otherwise it answers as a code that doesn't exist, except to who is in the room or already waits. `RoomAsksTest.withAskingOffTheLinkIsLikeOneThatOpensNothing`.
- **Trying codes is slowed down** (`CodeTries`): 10 that don't exist in a minute, for each person and each address, and then 429. Each is counted before it's looked up, so many at once don't pass either. `RoomInvitesTest.whoTriesManyCodesWaitsAndTheOthersDont`.
- **Nobody keeps a way back:** the unused invites of whoever stops being an owner or a moderator, or leaves, are revoked at that moment, and nobody is ever shown the code of someone else's. `RoomInvitesTest.whoNoLongerLooksAfterTheRoomCantComeBackWithTheirOwn`, `anothersInviteShowsNoCodeSoNobodyKeepsAWayBack`.
- **Of two decisions at once only one counts**: an admin's yes and another's no, an invite used and revoked, someone let in and removed from Xovê. `InviteRaceTest`.

## LiveKit webhooks

`POST /api/livekit/webhook` has no login: LiveKit isn't a user. Instead, each call carries LiveKit's signature, and `LiveKitWebhookVerifier` refuses it (401, nothing changes) unless all of this holds:

- a JWT signed with the shared secret (`HS256`), issued by the API's key;
- not expired and not from the future (with 60 seconds for the clocks to disagree);
- its `sha256` claim matches the body exactly, so the body can't be changed after signing.

`LiveKitWebhookVerifierTest` covers each case (`refusesAnotherSecret`, `refusesAnotherKey`, `refusesAnExpiredSignature`, `refusesASignatureFromTheFuture`, `refusesABodyChangedAfterSigning`); `LiveKitWebhookControllerTest.refusesUnsignedOrForgedEventsAndChangesNothing`. Events from any other room are ignored (`ignoresEventsFromAnotherRoom`), so one environment's LiveKit can't affect another's API.

## The event stream

- **A chat message reaches only who has a seat in its room as it's passed on**, asked of the room then, not of what each stream last knew: who just left, was taken out or only waits for a seat gets nothing. Writing takes a seat too; to anyone who isn't a member, the room doesn't exist (404). The text is in no database, log or Kafka, can't carry control or direction-changing characters, and is never markup; a person sends 5 in 5 seconds at most. `ChatFlowTest`, `ChatControllerTest`, `SentLatelyTest`.
- **The API remembers a chat's last messages only in memory**, and only how they start: 500 in a room, for 12 hours at most, and nothing once the room empties. Nobody can read them by asking. Words and reactions of a deleted message go at once. `RememberedTest`, `ChatFlowTest.nothingOfItIsLogged`.
- **Nobody puts words in another's mouth:** what an answer repeats is given by the API from the message itself; an app sends only its code. `ChatFlowTest.anAnswerSaysWhatItAnswersInTheApisWords`.
- **A reaction is one emoji and never text**, one of each kind for each person, 20 kinds on a message and 20 times in 10 seconds at most. `EmojiTest`, `ChatTest`.
- **Who is writing is told only to the others with a seat**, with the name the API knows, never one from the request. It's kept nowhere, not even in memory but for how often someone says it: 10 times in 10 seconds at most, apart from their messages. `ChatFlowTest.onlyTheOthersWithASeatHearWhoIsWritingWithTheNameTheApiKnows`, `ChatTest.writingHasALimitOfItsOwn`.
- **Deleting someone else's message takes a role above theirs,** asked of the database each time: the owner anyone's, a Moderator a Member's. `RoleTest`, `ChatFlowTest.theOwnerDeletesAnyonesAModeratorAMembersAndAMemberOnlyTheirs`.
- **Each page hears only what its person may see** ([Events](events.md)): every event has an audience (members, the seated, admins, one person), and the API checks it against the stream's person before writing. A waiting member gets no room; only admins hear the access requests; my seat and my access are mine alone. `EventHubTest.eventsGoToWhoMayHearThem`, `EventsControllerTest`.
- **What goes on in a room people created reaches only the apps of those with a seat in it**; its other members hear who is in, who is live with a screen or a camera, and that something else seen from outside changed. Nobody else hears anything. `TabTest`, `InsideFlowTest`.
- **From outside, a room's members can ask who is in it and since when, what each one shares, how many wait, and each stream's cover** (`GET /api/rooms/{room}/outside`): nothing that leads to the video, and 404 for everyone else, as for a room that doesn't exist. This view shows no picture of a stream, only its cover ([a still](#stills-of-someones-screen) is asked for apart). A cover is 32 × 18 colours, exactly 1,728 bytes, in which no text or face can be read; only the person who shares can set it, and it's gone with the stream. `OutsideTest`, `CoverTest`.
- **What someone may see changing** (let in, removed, a seat gained or lost) sends them a fresh snapshot; a removed member's streams are closed.
- **Signed in only, 5 tabs at most** per person (429 past that), so one person can't hold the API's streams open by the hundred. A stream that says its app's run (`run`) replaces only that same person's: another person's word, even the same, closes nothing. `EventHubTest.anotherPersonsSameWordReplacesNothing`.
- **Codes, never ids,** on the stream as everywhere: `NoIdsLeaveTheApiTest.theEventStreamUsesCodes`.

## Stills of someone's screen

A room's members, in it or not, can see a small picture of what's live there ([API](api.md#the-stills-of-live-streams)). It's a picture of someone's screen, so:

- **Only the room's members get it**, asked of the database every time; to anyone else the room doesn't exist. `StillsTest.onlyTheRoomsMembersLookAndNobodyElseMakesItStart`.
- **Only its own person sends one**, of a stream of theirs that's live at that moment, with a seat in the room. Nothing starts a stream: the API only asks for a picture of one. `StillsTest.onlyItsOwnPersonSendsOneOfALiveStream`, `whatIsntLiveIsNeverAskedFor`.
- **Only while someone looks who may.** Nothing is asked for, and nothing taken, without someone who asked in the last 30 seconds and is still a member. `withNobodyLookingNothingIsAskedForNorTaken`, `halfAMinuteAfterTheLastLookNothingIsTakenNorShown`, `someoneTakenOutOfTheRoomSeesNothingAndNothingIsTakenForThem`. The sharer isn't told who looks.
- **Whoever shares may turn it off,** also before the stream starts. The last picture is gone at once, and none is taken until they turn it on: one that was on its way when they turned it off is refused, and never turns it on. `turnedOffItsGoneAtOnceAndNothingIsAskedForNorTaken`, `aStillThatWasOnItsWayDoesntBringItBack`, `aStreamCanStartOffAndStaysAsItWasWhenItsAppSaysItAgain`.
- **Only in memory, one for each stream, the newest.** It's a field of the live stream (`Still`), so it's gone with it: stopped, out of the room, without a seat, the room deleted, or another connection in its place. `StreamStillTest`, `StillsTest.itIsGoneWithItsStreamHoweverThatEnds`. It's dropped when the last one looking closes the page, or within 10 seconds of their last 30 running out, and never shown past 30 seconds. It's in no table, log or event, and `no-store` keeps it out of every cache.
- **Never near a disk.** The body is the picture itself, since a form's file goes through a temporary one, and it's read and written with memory streams, since ImageIO's own choice is a file. `StillPictureTest.itNeverPassesThroughAFile`.
- **Checked as every picture** (`ImageCheck`): a real JPEG, its size read before it's decoded, drawn again into a new file with nothing else that came with it. Up to 200 KB, of which no more is read, 640 pixels on a side, and 10 a minute. `StillPictureTest`, `StillsTest.tenInAMinuteAndThenTheyWait`.

## Around the API

- **The database and Kafka** have no public port: only the API reaches them, each on its own private network.
- **The API publishes no port** either: only the reverse proxy (HTTPS) and LiveKit's media ports face the internet.
- **The API's description and its page** (OpenAPI, Swagger UI) are served only when `XOVE_API_DOCS=true`, which only a developer's machine sets: on the servers both addresses answer 404 (`ApiDocsOffTest`). The description is a file in this repo ([API](api.md#reading-the-description)), as public as the code it comes from.
- **Settings and secrets** come from environment variables, set per environment outside this repo; none are in the code or the image.
- **Every change** passes a vulnerability scan of the image and dependencies (Trivy) and a static analysis of the code (Semgrep) before it can be merged ([`ci.yml`](../.github/workflows/ci.yml)).

## Known trust boundaries

Accepted for a small group of friends, and written down so they're decisions, not surprises:

- **The 6-stream limit isn't LiveKit's.** Any seated member's token may publish a screen and a camera; the limit is enforced by the API's list and the web app.
- **In today's room, a voice could be sent on its own.** Any seated member's token may publish a microphone; the web app sends it only with a screen or a camera, by the sharer's choice, but LiveKit can't tell the difference, so a modified client could send a voice alone.
- **In today's room, a token outlives a seat.** It stays valid for its hour, so someone whose seat ran out could rejoin LiveKit with an old one until it expires.
- **A new Google account with a known email takes over that user.** Signing in with a Google account the API doesn't know yet matches an existing user by email and links the new account to it. Normally only one Google account holds a given email at a time, so this mostly matters for accounts created before Google's id was stored, or an email that moved to a new Google account.
- **If LiveKit can't be reached**, someone taken out of a room may go on seeing its video until they close it: the API gives up after three tries. They hear nothing more of it and get no new pass. The same goes for someone taken out as the API restarts, and for a program that never asks for its seat again after a restart: LiveKit doesn't say again who is in.
- **After an API restart, the API takes a page's word** for its LiveKit connection when it asks for its seat again, so a member could keep a seat they don't use.
- **What an app says of its requests is only compared with the same person's** ([API](api.md#requests-that-arrive-late)): a false mark can only get that person's own requests refused or done. The API remembers at most 8 apps of each.

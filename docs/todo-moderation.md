# To do: moderation

Asked for by the owner on 16 Dec 2026. Delete this file when every box is ticked.

Written, in both apps and the backend:

- [x] **Notify moderators about new "Help and feedback" messages.** `push_on_feedback`, a "New feedback" switch and Android channel, and a tap that opens the Feedback page, which moderators can now read and mark done. The sender's email address is still sent to admins only.
- [x] **A list of every story automatically hidden for low quality**, from the row at the top of the moderation screen (`LowQualityScreen`, `moderation_low_quality_libs`).

Before it works for anyone:

- [ ] Commit and push, and read the **iOS / Compile check** log (Swift hasn't been compiled; Android has).
- [ ] Apply `supabase/migrations/20261216150000_moderator_feedback_and_low_quality.sql` (it hasn't been run anywhere yet) and deploy `send-push`, together. Do this before anyone gets a build with these changes: the notification settings screen needs the new column.
- [ ] Try it: send feedback from another account, and open the hidden stories list as a moderator.

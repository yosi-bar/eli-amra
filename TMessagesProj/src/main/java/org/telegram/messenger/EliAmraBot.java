package org.telegram.messenger;

/**
 * אלי עמרה: keeps the movies & series bot pinned at the top of the chat list.
 */
public class EliAmraBot {

    public static final String BOT_USERNAME = "eliamra111bot";

    private static final long MIN_INTERVAL_MS = 30_000;
    private static final long[] lastRun = new long[UserConfig.MAX_ACCOUNT_COUNT];

    /** Call on the UI thread, e.g. when the chat list is shown. */
    public static void ensurePinned(int account) {
        if (account < 0 || account >= lastRun.length || !UserConfig.getInstance(account).isClientActivated()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastRun[account] < MIN_INTERVAL_MS) {
            return;
        }
        lastRun[account] = now;

        MessagesController controller = MessagesController.getInstance(account);
        controller.getUserNameResolver().resolve(BOT_USERNAME, peerId -> {
            if (peerId == null || peerId == Long.MAX_VALUE || peerId == 0) {
                return;
            }
            if (controller.dialogs_dict.get(peerId) == null) {
                // First run only: start the bot so it gets a chat; it will be pinned on the next check.
                android.content.SharedPreferences prefs = controller.getMainSettings();
                if (!prefs.getBoolean("eliamra_bot_started", false)) {
                    prefs.edit().putBoolean("eliamra_bot_started", true).apply();
                    SendMessagesHelper.getInstance(account).sendMessage(SendMessagesHelper.SendMessageParams.of("/start", peerId));
                    lastRun[account] = 0;
                    AndroidUtilities.runOnUIThread(() -> ensurePinned(account), 3000);
                }
                return;
            }
            controller.pinDialog(peerId, true, null, 0);
        });
    }
}

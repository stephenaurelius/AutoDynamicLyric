package com.dynamiclyrics

import android.service.notification.NotificationListenerService

/**
 * Exists so the user can grant notification access, which is what allows
 * MediaSessionManager.getActiveSessions() to expose other apps' media sessions.
 */
class NowPlayingListenerService : NotificationListenerService()

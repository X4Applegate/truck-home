// Copyright 2026 Richard Applegate, https://github.com/X4Applegate/truck-home
// SPDX-License-Identifier: Apache-2.0
package io.richardapplegate.trucklauncher;

import android.service.notification.NotificationListenerService;

/** Android requires a notification listener before an app may control other apps' music. Notifications are ignored. */
public class MusicAccess extends NotificationListenerService {
}

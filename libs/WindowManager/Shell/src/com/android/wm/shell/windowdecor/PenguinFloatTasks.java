/*
 * Copyright (C) 2026 The PenguinOS Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.wm.shell.windowdecor;

import static android.app.ActivityTaskManager.INVALID_TASK_ID;
import static android.app.WindowConfiguration.ACTIVITY_TYPE_STANDARD;
import static android.app.WindowConfiguration.ACTIVITY_TYPE_UNDEFINED;

import android.app.TaskInfo;
import android.content.Context;
import android.provider.Settings;

/** An app task in freeform outside any desk floats instead of opening a desk. */
public final class PenguinFloatTasks {

    private PenguinFloatTasks() {}

    public static boolean isEnabled(Context context) {
        return Settings.Global.getInt(context.getContentResolver(),
                "penguin_floating_windows", 0) != 0;
    }

    public static boolean isOutsideDesk(TaskInfo taskInfo) {
        return taskInfo.isFreeform()
                && (taskInfo.getActivityType() == ACTIVITY_TYPE_STANDARD
                        || (taskInfo.getActivityType() == ACTIVITY_TYPE_UNDEFINED
                                && taskInfo.realActivity != null))
                && taskInfo.parentTaskId == INVALID_TASK_ID;
    }
}

package com.doujiao.remote.input

fun inputEnabled(
    control: Boolean,
    currentSession: Boolean,
    foreground: Boolean,
    displayReady: Boolean,
    channelOpen: Boolean
) = control && currentSession && foreground && displayReady && channelOpen

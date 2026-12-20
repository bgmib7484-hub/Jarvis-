package com.jarvis.assistant

import android.app.Application
import com.jarvis.assistant.service.JarvisController
import com.jarvis.assistant.service.JarvisForegroundService

class JarvisApp : Application() {
    lateinit var controller: JarvisController
        private set

    override fun onCreate() {
        super.onCreate()
        JarvisForegroundService.ensureChannel(this)
        controller = JarvisController(this)
    }
}

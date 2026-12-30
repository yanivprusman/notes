package com.automatelinux.notes

import android.app.Application

class NotesApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Images.init(this)
        Store.init(this)
    }
}

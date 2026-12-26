package vn.edu.course.follow

import android.app.Application
import com.google.firebase.appcheck.FirebaseAppCheck
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class FollowApp : Application() {
    override fun onCreate() {
        super.onCreate()
        if (!BuildConfig.FIREBASE_CONFIGURED) return
        FirebaseAppCheck.getInstance().installAppCheckProviderFactory(appCheckProvider())
    }
}

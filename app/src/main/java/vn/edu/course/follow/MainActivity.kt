package vn.edu.course.follow

import android.app.NotificationManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import dagger.hilt.android.AndroidEntryPoint
import vn.edu.course.follow.data.RequestMessagingService
import vn.edu.course.follow.presentation.FamilyViewModel
import vn.edu.course.follow.ui.FollowRoot
import vn.edu.course.follow.ui.FollowTheme

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val model by viewModels<FamilyViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent { FollowTheme { FollowRoot(model) } }
    }

    override fun onResume() {
        super.onResume()
        getSystemService(NotificationManager::class.java).cancel(RequestMessagingService.REQUEST_ID)
    }
}

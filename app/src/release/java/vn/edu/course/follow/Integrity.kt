package vn.edu.course.follow

import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory

internal fun appCheckProvider() = PlayIntegrityAppCheckProviderFactory.getInstance()

package com.mymijia.phone

import android.app.Application
import com.mymijia.phone.data.BindingStore
import com.mymijia.phone.data.BulbManager
import com.mymijia.phone.data.MiHomeRepository
import com.mymijia.phone.data.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class App : Application() {

    val repository by lazy { MiHomeRepository() }
    val sessionStore by lazy { SessionStore(this) }
    val bindingStore by lazy { BindingStore(this) }
    val manager by lazy { BulbManager(repository, sessionStore, bindingStore) }

    /** Process-wide scope for quick settings tile work that outlives the tile service. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
}

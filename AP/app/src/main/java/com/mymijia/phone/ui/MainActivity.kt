package com.mymijia.phone.ui

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.mymijia.phone.App
import com.mymijia.phone.R
import com.mymijia.phone.data.BulbMatcher
import com.mymijia.phone.data.NotLoggedInException
import com.mymijia.phone.data.bulbErrorText
import com.mymijia.phone.data.causes
import com.mymijia.phone.data.isAuthFailure
import com.mymijia.phone.data.isNetworkFailure
import com.mymijia.phone.data.needsVerification
import com.mymijia.phone.databinding.ActivityMainBinding
import com.mymijia.phone.databinding.ViewDevicesBinding
import com.mymijia.phone.databinding.ViewLoginBinding
import com.mymijia.phone.model.HomeDevice
import com.mymijia.phone.tile.BulbTileService
import java.net.SocketTimeoutException
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import miwu.miot.exception.MiotBusinessException

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val app by lazy { application as App }

    private var devicesView: ViewDevicesBinding? = null
    private var adapter: DeviceAdapter? = null
    private var devices: List<HomeDevice> = emptyList()
    private var loading = false
    private var toggling = false
    private var qrJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (app.manager.session() == null) {
            showLogin()
        } else {
            showDevices(showSpinner = false)
            // Show the last known device list right away; refresh it in the background.
            val cached = app.manager.cachedDevices()
            if (!cached.isNullOrEmpty()) {
                devices = BulbMatcher.filterTarget(cached)
                adapter?.submit(BulbMatcher.sortForDisplay(devices), app.manager.binding()?.device?.did)
            }
            loadDevices()
        }
    }

    override fun onResume() {
        super.onResume()
        // The quick settings tile may have changed the state while we were in background.
        if (devicesView != null) updateBoundCard()
    }

    override fun onDestroy() {
        qrJob?.cancel()
        super.onDestroy()
    }

    // ----- QR login -----

    private fun showLogin() {
        qrJob?.cancel()
        loading = false
        adapter = null
        devicesView = null
        binding.container.removeAllViews()

        val view = ViewLoginBinding.inflate(layoutInflater, binding.container, false)
        binding.container.addView(view.root)
        view.retry.setOnClickListener { startQrLogin(view) }
        startQrLogin(view)
    }

    private fun startQrLogin(view: ViewLoginBinding) {
        qrJob?.cancel()
        view.error.visibility = View.GONE
        view.retry.visibility = View.GONE
        view.qrProgress.visibility = View.VISIBLE
        view.qrcode.setImageDrawable(null)
        view.hint.setText(R.string.login_generating)

        qrJob = lifecycleScope.launch {
            while (isActive) {
                val qr = app.repository.generateLoginQrCode().getOrElse { error ->
                    showQrError(view, qrErrorText(error))
                    return@launch
                }
                if (isFinishing || isDestroyed) return@launch

                val bitmap = QrCodeBitmap.create(qr.content)
                if (bitmap == null) {
                    showQrError(view, getString(R.string.login_qr_failed))
                    return@launch
                }
                view.qrcode.setImageBitmap(bitmap)
                view.qrProgress.visibility = View.GONE
                view.hint.setText(R.string.login_waiting)

                val result = app.repository.loginByQrCode(qr.loginUrl)
                if (isFinishing || isDestroyed) return@launch

                result.onSuccess { user ->
                    app.sessionStore.write(user)
                    BulbTileService.requestRefresh(this@MainActivity)
                    showDevices()
                    loadDevices()
                    return@launch
                }

                val error = result.exceptionOrNull()
                if (error is SocketTimeoutException || error is TimeoutException) {
                    // The QR code expired; request a new one.
                    view.qrProgress.visibility = View.VISIBLE
                    view.qrcode.setImageDrawable(null)
                    view.hint.setText(R.string.login_generating)
                    continue
                }
                showQrError(view, qrErrorText(error))
                return@launch
            }
        }
    }

    private fun showQrError(view: ViewLoginBinding, message: String) {
        view.qrProgress.visibility = View.GONE
        view.hint.setText(R.string.login_scan_hint)
        view.error.text = message
        view.error.visibility = View.VISIBLE
        view.retry.visibility = View.VISIBLE
    }

    private fun qrErrorText(error: Throwable?): String = when {
        error == null -> getString(R.string.error_unknown)
        error.needsVerification() -> getString(R.string.error_need_verification)
        error.isAuthFailure() -> getString(R.string.error_login_expired)
        error.isNetworkFailure() -> getString(R.string.error_network)
        else -> businessText(error) ?: getString(R.string.login_qr_failed)
    }

    // ----- Devices & bound bulb -----

    private fun showDevices(showSpinner: Boolean = true) {
        qrJob?.cancel()
        loading = false
        toggling = false
        adapter = null
        binding.container.removeAllViews()

        val view = ViewDevicesBinding.inflate(layoutInflater, binding.container, false)
        binding.container.addView(view.root)
        devicesView = view

        val listAdapter = DeviceAdapter(::pickDevice)
        adapter = listAdapter
        view.recycler.layoutManager = LinearLayoutManager(this)
        view.recycler.adapter = listAdapter
        view.retry.setOnClickListener { loadDevices() }
        view.toggleButton.setOnClickListener { toggleBulb() }
        // Hidden entry points: long-press the title to refresh or sign out.
        view.title.setOnLongClickListener {
            showOptions()
            true
        }
        updateBoundCard()
        if (showSpinner) setLoading(view, true) else view.statusBox.visibility = View.GONE
    }

    private fun loadDevices() {
        val view = devicesView ?: return
        if (loading) return

        loading = true
        if (devices.isEmpty()) setLoading(view, true)

        lifecycleScope.launch {
            val result = app.manager.loadDevices()
            loading = false
            if (isFinishing || isDestroyed) return@launch
            val currentView = devicesView ?: return@launch

            result.onSuccess { loaded ->
                devices = BulbMatcher.filterTarget(loaded.devices)
                adapter?.submit(
                    BulbMatcher.sortForDisplay(devices),
                    app.manager.binding()?.device?.did,
                )
                if (devices.isEmpty()) {
                    showStatus(currentView, getString(R.string.no_devices), showRetry = true)
                } else {
                    currentView.statusBox.visibility = View.GONE
                }
                if (loaded.failedHomes > 0) {
                    Toast.makeText(this@MainActivity, R.string.all_homes_failed, Toast.LENGTH_SHORT).show()
                }
                updateBoundCard()
                autoBindAndRefreshState()
            }.onFailure { error ->
                if (error is NotLoggedInException || error.isAuthFailure()) {
                    handleAuthExpired()
                } else if (devices.isEmpty()) {
                    adapter?.submit(emptyList(), null)
                    showStatus(currentView, bulbErrorText(this@MainActivity, error), showRetry = true)
                } else {
                    // Keep showing the cached list; the refresh just failed.
                    Toast.makeText(
                        this@MainActivity,
                        bulbErrorText(this@MainActivity, error),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    /**
     * Binds the 融富府 bulb automatically on first use, then reads its state
     * so the tile and the card show something meaningful right away.
     */
    private fun autoBindAndRefreshState() {
        lifecycleScope.launch {
            val current = app.manager.binding()
            // Also rebind when the stored device is no longer the 融富府灯泡 shown.
            val stale = current != null && devices.none { it.device.did == current.device.did }
            if (current == null || stale) {
                val match = BulbMatcher.pickDefault(devices)
                if (match != null) {
                    val bound = app.manager.bind(match).getOrNull()
                    if (bound != null) {
                        BulbTileService.requestRefresh(this@MainActivity)
                        if (isFinishing || isDestroyed) return@launch
                        adapter?.submit(
                            BulbMatcher.sortForDisplay(devices),
                            bound.device.did,
                        )
                        updateBoundCard()
                    }
                }
            }
            refreshBulbState()
        }
    }

    private fun refreshBulbState() {
        if (toggling || app.manager.binding() == null) return
        val view = devicesView ?: return
        if (app.manager.binding()?.lastOn == null) {
            view.boundState.setText(R.string.state_loading)
        }
        lifecycleScope.launch {
            val result = app.manager.refreshPower()
            if (isFinishing || isDestroyed) return@launch
            result.onSuccess {
                BulbTileService.requestRefresh(this@MainActivity)
                if (!toggling) updateBoundCard()
            }.onFailure { error ->
                if (error is NotLoggedInException || error.isAuthFailure()) {
                    handleAuthExpired()
                } else if (!toggling) {
                    updateBoundCard()
                }
            }
        }
    }

    private fun pickDevice(device: HomeDevice) {
        if (toggling) return
        lifecycleScope.launch {
            val result = app.manager.bind(device)
            if (isFinishing || isDestroyed) return@launch
            result.onSuccess { bound ->
                BulbTileService.requestRefresh(this@MainActivity)
                adapter?.submit(BulbMatcher.sortForDisplay(devices), bound.device.did)
                updateBoundCard()
                Toast.makeText(
                    this@MainActivity,
                    getString(R.string.toast_bound, bound.name),
                    Toast.LENGTH_SHORT,
                ).show()
                refreshBulbState()
            }.onFailure { error ->
                Toast.makeText(
                    this@MainActivity,
                    bulbErrorText(this@MainActivity, error),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    private fun toggleBulb() {
        if (toggling || app.manager.binding() == null) return
        toggling = true
        updateBoundCard()
        lifecycleScope.launch {
            val result = app.manager.togglePower()
            toggling = false
            if (isFinishing || isDestroyed) return@launch
            result.onSuccess { on ->
                BulbTileService.requestRefresh(this@MainActivity)
                updateBoundCard()
                val name = app.manager.binding()?.name?.takeIf { it.isNotBlank() }
                    ?: getString(R.string.tile_label)
                Toast.makeText(
                    this@MainActivity,
                    getString(
                        R.string.toast_state,
                        name,
                        getString(if (on) R.string.state_on else R.string.state_off),
                    ),
                    Toast.LENGTH_SHORT,
                ).show()
            }.onFailure { error ->
                if (error is NotLoggedInException || error.isAuthFailure()) {
                    handleAuthExpired()
                } else {
                    updateBoundCard()
                    Toast.makeText(
                        this@MainActivity,
                        bulbErrorText(this@MainActivity, error),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    private fun updateBoundCard() {
        val view = devicesView ?: return
        val bound = app.manager.binding()
        if (bound == null) {
            view.boundName.setText(R.string.not_bound_title)
            view.boundState.setText(R.string.not_bound_state)
            view.boundState.setTextColor(getColor(R.color.text_secondary))
            view.toggleButton.visibility = View.GONE
            return
        }
        view.boundName.text = bound.name.ifBlank { getString(R.string.tile_label) }
        view.toggleButton.visibility = View.VISIBLE
        view.toggleButton.isEnabled = !toggling
        when {
            toggling -> {
                view.boundState.setText(R.string.state_toggling)
                view.boundState.setTextColor(getColor(R.color.text_secondary))
            }
            bound.lastOn == true -> {
                view.boundState.setText(R.string.state_on)
                view.boundState.setTextColor(getColor(R.color.mijia_orange))
                view.toggleButton.setText(R.string.action_turn_off)
            }
            bound.lastOn == false -> {
                view.boundState.setText(R.string.state_off)
                view.boundState.setTextColor(getColor(R.color.text_secondary))
                view.toggleButton.setText(R.string.action_turn_on)
            }
            else -> {
                view.boundState.setText(R.string.state_unknown)
                view.boundState.setTextColor(getColor(R.color.text_secondary))
                view.toggleButton.setText(R.string.action_toggle)
            }
        }
    }

    private fun handleAuthExpired() {
        app.repository.close()
        app.sessionStore.clear()
        BulbTileService.requestRefresh(this)
        devices = emptyList()
        toggling = false
        showLogin()
        Toast.makeText(this, R.string.error_login_expired, Toast.LENGTH_SHORT).show()
    }

    private fun setLoading(view: ViewDevicesBinding, isLoading: Boolean) {
        view.statusBox.visibility = View.VISIBLE
        view.progress.visibility = if (isLoading) View.VISIBLE else View.GONE
        view.retry.visibility = View.GONE
        if (isLoading) {
            view.status.setText(R.string.loading_devices)
        }
    }

    private fun showStatus(view: ViewDevicesBinding, message: String, showRetry: Boolean) {
        view.statusBox.visibility = View.VISIBLE
        view.progress.visibility = View.GONE
        view.status.text = message
        view.retry.visibility = if (showRetry) View.VISIBLE else View.GONE
    }

    private fun showOptions() {
        if (devicesView == null) return
        AlertDialog.Builder(this)
            .setItems(
                arrayOf(
                    getString(R.string.action_refresh),
                    getString(R.string.action_logout)
                )
            ) { _, which ->
                when (which) {
                    0 -> loadDevices()
                    1 -> confirmLogout()
                }
            }
            .show()
    }

    private fun confirmLogout() {
        AlertDialog.Builder(this)
            .setMessage(R.string.logout_confirm)
            .setPositiveButton(R.string.action_logout) { _, _ ->
                app.manager.logout()
                BulbTileService.requestRefresh(this)
                devices = emptyList()
                adapter = null
                showLogin()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun businessText(error: Throwable): String? = error.causes().firstNotNullOfOrNull { cause ->
        (cause as? MiotBusinessException)?.let { getString(R.string.error_business, it.code) }
    }
}

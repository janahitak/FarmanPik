package com.hokmpik.game.ui

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.hokmpik.game.R
import com.hokmpik.game.databinding.FragmentLobbyBinding
import com.hokmpik.game.model.DiscoveredHost
import com.hokmpik.game.model.JokerBurnMode
import com.hokmpik.game.model.LobbySeat
import com.hokmpik.game.model.PlayerProfilePrefs
import com.hokmpik.game.network.LobbyMessage
import com.hokmpik.game.network.LobbyProtocol
import com.hokmpik.game.network.LocalGameClient
import com.hokmpik.game.network.LocalGameServer
import com.hokmpik.game.network.LocalHostDiscovery

class LobbyFragment : Fragment(), VisionModeListener {

    companion object {
        private const val ARG_IS_HOST = "arg_is_host"
        fun newInstance(isHost: Boolean) = LobbyFragment().apply {
            arguments = Bundle().apply { putBoolean(ARG_IS_HOST, isHost) }
        }
    }

    private var _binding: FragmentLobbyBinding? = null
    private val binding get() = _binding!!

    private var isHost: Boolean = true
    private var server: LocalGameServer? = null
    private var client: LocalGameClient? = null
    private var beaconBroadcaster: LocalHostDiscovery.HostBeaconBroadcaster? = null
    private var hostScanner: LocalHostDiscovery.HostDiscoveryScanner? = null
    private var transitioningToGame: Boolean = false
    private var localSeatIndex: Int = 0
    private var latestSeats: List<LobbySeat> = LobbyProtocol.defaultSeats()
    private var isConnectedToHost: Boolean = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentLobbyBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val activity = requireActivity() as MainActivity
        isHost = arguments?.getBoolean(ARG_IS_HOST, true) ?: true
        transitioningToGame = false

        activity.closeNetworkSession()

        if (isHost) {
            setupHostMode(activity)
        } else {
            setupClientMode(activity)
        }

        activity.visionManager.bindAccessibleButton(
            binding.btnStartMatch,
            activity.audioManager,
            "btn_start.mp3"
        ) {
            if (!isHost) return@bindAccessibleButton
            if (latestSeats.size < 4 || !latestSeats.all { it.connected }) {
                binding.tvConnectionInfo.announceForAccessibility("برای آغاز بازی باید هر ۴ بازیکن متصل باشند.")
                return@bindAccessibleButton
            }
            val selectedBurnMode = getSelectedBurnMode()
            val finalSeats = server?.broadcastStart(selectedBurnMode.code) ?: latestSeats
            openGameTable(selectedBurnMode.code, localSeatIndex = 0, seats = finalSeats)
        }

        onVisionModeChanged(activity.visionManager.isVisionMode)
    }

    private fun getSelectedBurnMode(): JokerBurnMode {
        return when (binding.rgJokerBurnMode.checkedRadioButtonId) {
            R.id.rbBurnMode1 -> JokerBurnMode.MODE_1
            R.id.rbBurnMode2 -> JokerBurnMode.MODE_2
            else -> JokerBurnMode.MODE_3
        }
    }

    private fun setupHostMode(activity: MainActivity) {
        localSeatIndex = 0
        binding.hostSettingsPanel.visibility = View.VISIBLE
        binding.hostTeamPanel.visibility = View.VISIBLE
        binding.discoveredHostsPanel.visibility = View.GONE
        binding.clientJoinPanel.visibility = View.GONE
        binding.btnStartMatch.isEnabled = false
        binding.btnStartMatch.alpha = 0.5f

        val hostProfile = PlayerProfilePrefs(requireContext()).load()
        val ip = LocalGameServer.getLocalIpAddress()
        binding.tvConnectionInfo.text = "هات‌اسپات گوشی را روشن کنید؛ مهمان‌ها به‌صورت خودکار میز شما را پیدا می‌کنند.\n(نشانی پشتیبان: $ip | درگاه: 8765)"

        val gameServer = LocalGameServer(
            hostProfile = hostProfile,
            onLobbyUpdated = { seats ->
                if (_binding == null || !isAdded) return@LocalGameServer
                latestSeats = seats
                renderSeatsList(seats, viewerSeat = 0)
            }
        )
        gameServer.onServerError = { err ->
            if (_binding != null && isAdded) {
                binding.tvConnectionInfo.text = "خطا در راه‌اندازی سرور: $err"
                binding.tvConnectionInfo.announceForAccessibility("خطا در راه‌اندازی سرور: $err")
            }
        }
        server = gameServer
        activity.activeServer = gameServer
        gameServer.start()

        beaconBroadcaster = LocalHostDiscovery.HostBeaconBroadcaster(
            hostProfile = hostProfile,
            tcpPort = 8765,
            getConnectedCount = { gameServer.getConnectedCount() }
        ).also { it.start() }

        binding.rgJokerBurnMode.setOnCheckedChangeListener { _, _ ->
            server?.updateBurnMode(getSelectedBurnMode().code)
        }

        activity.visionManager.bindAccessibleButtonWithAnnouncement(
            binding.btnSwap12,
            "جابه‌جایی جایگاه دو و سه"
        ) {
            server?.swapGuestSeats(1, 2)
            binding.btnSwap12.announceForAccessibility("جایگاه دو و سه جابه‌جا شد")
        }
        activity.visionManager.bindAccessibleButtonWithAnnouncement(
            binding.btnSwap23,
            "جابه‌جایی جایگاه سه و چهار"
        ) {
            server?.swapGuestSeats(2, 3)
            binding.btnSwap23.announceForAccessibility("جایگاه سه و چهار جابه‌جا شد")
        }
        activity.visionManager.bindAccessibleButtonWithAnnouncement(
            binding.btnRandomTeams,
            "تشکیل تیم تصادفی"
        ) {
            server?.randomizeTeams()
            binding.btnRandomTeams.announceForAccessibility("تیم‌بندی تصادفی انجام شد")
        }
    }

    private fun setupClientMode(activity: MainActivity) {
        binding.hostSettingsPanel.visibility = View.GONE
        binding.hostTeamPanel.visibility = View.GONE
        binding.discoveredHostsPanel.visibility = View.VISIBLE
        binding.clientJoinPanel.visibility = View.GONE
        binding.btnStartMatch.isEnabled = false
        binding.btnStartMatch.alpha = 0.5f
        binding.tvConnectionInfo.text = "به وای‌فای هات‌اسپات میزبان وصل شوید؛ میزهای فعال به‌صورت خودکار نمایش داده می‌شوند."
        binding.tvPlayersList.text = "در انتظار انتخاب میزبان..."

        activity.visionManager.bindAccessibleButtonWithAnnouncement(
            binding.btnToggleManualIp,
            "اتصال دستی با نشانی آی‌پی"
        ) {
            val showManual = binding.clientJoinPanel.visibility != View.VISIBLE
            binding.clientJoinPanel.visibility = if (showManual) View.VISIBLE else View.GONE
        }

        activity.visionManager.bindAccessibleButtonWithAnnouncement(
            binding.btnConnectHost,
            "اتصال به میزبان"
        ) {
            val ip = binding.etHostIp.text.toString().trim()
            if (ip.isEmpty()) {
                binding.tvPlayersList.text = "لطفاً نشانی IP معتبر وارد کنید."
                return@bindAccessibleButtonWithAnnouncement
            }
            connectToHost(activity, ip, 8765)
        }

        startHostScanner(activity)
    }

    private fun startHostScanner(activity: MainActivity) {
        if (isHost || transitioningToGame || isConnectedToHost || _binding == null || !isAdded) return
        hostScanner?.stop()
        binding.tvDiscoveryStatus.text = "در حال جستجوی خودکار میزبان در هات‌اسپات..."
        hostScanner = LocalHostDiscovery.HostDiscoveryScanner(
            context = requireContext(),
            onHostsUpdated = { hosts ->
                if (_binding == null || !isAdded) return@HostDiscoveryScanner
                renderDiscoveredHosts(activity, hosts)
            }
        ).also { it.start() }
    }

    private fun renderDiscoveredHosts(activity: MainActivity, hosts: List<DiscoveredHost>) {
        val container = binding.discoveredHostsContainer
        container.removeAllViews()

        if (isConnectedToHost) {
            binding.tvDiscoveryStatus.text = "متصل به میزبان شد."
            return
        }

        if (hosts.isEmpty()) {
            binding.tvDiscoveryStatus.text = "در حال جستجوی خودکار میزبان در هات‌اسپات..."
            return
        }

        binding.tvDiscoveryStatus.text = "میزبان‌های پیدا‌شده (برای پیوستن لمس کنید):"
        val density = resources.displayMetrics.density
        val minHeightPx = (52 * density).toInt()
        val marginBottomPx = (8 * density).toInt()
        val isVision = activity.visionManager.isVisionMode

        hosts.forEach { host ->
            val label = "پیوستن به میز ${host.hostEmoji} ${host.hostName} (${host.connectedCount} از ${host.maxPlayers})"
            val btn = Button(requireContext()).apply {
                text = label
                contentDescription = label
                textSize = if (isVision) 17f else 15f
                if (isVision) {
                    backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.vision_btn_bg))
                    setTextColor(ContextCompat.getColor(context, R.color.vision_btn_fg))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = marginBottomPx
                }
                minimumHeight = minHeightPx
            }
            activity.visionManager.bindAccessibleButton(btn, activity.audioManager, "btn_join.mp3") {
                connectToHost(activity, host.ip, host.port)
            }
            container.addView(btn)
        }
    }

    private fun connectToHost(activity: MainActivity, ip: String, port: Int) {
        val myProfile = PlayerProfilePrefs(requireContext()).load()
        client?.disconnect()
        isConnectedToHost = false
        binding.tvPlayersList.text = "در حال اتصال به میزبان..."

        val gameClient = LocalGameClient(
            profile = myProfile,
            onConnected = {
                if (_binding == null || !isAdded) return@LocalGameClient
                isConnectedToHost = true
                hostScanner?.stop()
                hostScanner = null
                binding.tvDiscoveryStatus.text = "متصل به میزبان شد."
                binding.discoveredHostsContainer.removeAllViews()
                binding.tvPlayersList.text = "متصل شد! در حال دریافت فهرست بازیکنان..."
            },
            onMessageReceived = { msg ->
                if (_binding == null || !isAdded) return@LocalGameClient
                when (msg) {
                    is LobbyMessage.LobbyState -> {
                        localSeatIndex = msg.yourSeat
                        latestSeats = msg.seats
                        renderSeatsList(msg.seats, viewerSeat = msg.yourSeat)
                    }
                    is LobbyMessage.StartMatch -> {
                        localSeatIndex = msg.yourSeat
                        latestSeats = msg.seats
                        openGameTable(msg.burnMode, localSeatIndex = msg.yourSeat, seats = msg.seats)
                    }
                    else -> {}
                }
            },
            onError = { err ->
                if (_binding == null || !isAdded) return@LocalGameClient
                isConnectedToHost = false
                binding.tvPlayersList.text = "خطای اتصال: $err"
                startHostScanner(activity)
            }
        )
        client = gameClient
        activity.activeClient = gameClient
        gameClient.connect(ip, port)
    }

    private fun renderSeatsList(seats: List<LobbySeat>, viewerSeat: Int) {
        val sb = StringBuilder()
        seats.sortedBy { it.seatIndex }.forEach { seat ->
            val seatNum = seat.seatIndex + 1
            val youTag = if (seat.seatIndex == viewerSeat) " (تو)" else ""
            val hostTag = if (seat.seatIndex == 0) " [میزبان]" else ""
            val statusText = if (seat.connected) "متصل" else "در انتظار..."
            sb.appendLine("جایگاه $seatNum — ${seat.emoji} ${seat.name}$youTag$hostTag | ${seat.teamPersianName} | $statusText")
        }
        binding.tvPlayersList.text = sb.toString().trim()

        if (isHost) {
            val allConnected = seats.size == 4 && seats.all { it.connected }
            binding.btnStartMatch.isEnabled = allConnected
            binding.btnStartMatch.alpha = if (allConnected) 1.0f else 0.5f
        }
    }

    private fun openGameTable(burnModeCode: Int, localSeatIndex: Int, seats: List<LobbySeat>) {
        if (!isAdded) return
        val act = activity as? MainActivity ?: return
        transitioningToGame = true
        beaconBroadcaster?.stop()
        beaconBroadcaster = null
        hostScanner?.stop()
        hostScanner = null

        val sorted = seats.sortedBy { it.seatIndex }
        val names = ArrayList(sorted.map { it.name })
        val emojis = ArrayList(sorted.map { it.emoji })
        act.navigateTo(
            GameTableFragment.newInstance(
                burnModeCode = burnModeCode,
                localSeatIndex = localSeatIndex,
                isHost = isHost,
                playerNames = names,
                playerEmojis = emojis
            )
        )
    }

    override fun onVisionModeChanged(isVisionMode: Boolean) {
        if (_binding == null || !isAdded) return
        val ctx = requireContext()
        val textColor = ContextCompat.getColor(ctx, if (isVisionMode) R.color.vision_text else R.color.normal_text)
        val inputBg = ContextCompat.getColor(ctx, if (isVisionMode) R.color.vision_surface else R.color.normal_surface)

        binding.tvLobbyHeader.setTextColor(textColor)
        binding.tvConnectionInfo.setTextColor(textColor)
        binding.tvDiscoveryStatus.setTextColor(textColor)
        binding.tvPlayersList.setTextColor(textColor)
        binding.tvTeamManageTitle.setTextColor(textColor)
        binding.tvJokerModeTitle.setTextColor(textColor)
        binding.rbBurnMode1.setTextColor(textColor)
        binding.rbBurnMode2.setTextColor(textColor)
        binding.rbBurnMode3.setTextColor(textColor)
        binding.etHostIp.setTextColor(textColor)
        binding.etHostIp.setBackgroundColor(inputBg)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        beaconBroadcaster?.stop()
        beaconBroadcaster = null
        hostScanner?.stop()
        hostScanner = null

        server?.onLobbyUpdated = null
        client?.detachListeners()

        if (!transitioningToGame) {
            (activity as? MainActivity)?.closeNetworkSession()
        }
        _binding = null
    }
}

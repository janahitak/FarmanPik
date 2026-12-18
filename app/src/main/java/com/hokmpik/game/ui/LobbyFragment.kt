package com.hokmpik.game.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.hokmpik.game.R
import com.hokmpik.game.databinding.FragmentLobbyBinding
import com.hokmpik.game.model.JokerBurnMode
import com.hokmpik.game.model.LobbySeat
import com.hokmpik.game.model.PlayerProfilePrefs
import com.hokmpik.game.network.LobbyMessage
import com.hokmpik.game.network.LobbyProtocol
import com.hokmpik.game.network.LocalGameClient
import com.hokmpik.game.network.LocalGameServer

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
    private var localSeatIndex: Int = 0
    private var latestSeats: List<LobbySeat> = LobbyProtocol.defaultSeats()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentLobbyBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val activity = requireActivity() as MainActivity
        isHost = arguments?.getBoolean(ARG_IS_HOST, true) ?: true

        if (isHost) {
            setupHostMode()
        } else {
            setupClientMode()
        }

        activity.visionManager.bindAccessibleButton(
            binding.btnStartMatch,
            activity.audioManager,
            "btn_start.mp3"
        ) {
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

    private fun setupHostMode() {
        localSeatIndex = 0
        binding.hostSettingsPanel.visibility = View.VISIBLE
        binding.hostTeamPanel.visibility = View.VISIBLE
        binding.clientJoinPanel.visibility = View.GONE

        val hostProfile = PlayerProfilePrefs(requireContext()).load()
        val ip = LocalGameServer.getLocalIpAddress()
        binding.tvConnectionInfo.text = "هات‌اسپات گوشی را روشن کنید.\nنشانی میزبان: $ip  |  درگاه: 8765"

        server = LocalGameServer(
            hostProfile = hostProfile,
            onLobbyUpdated = { seats ->
                latestSeats = seats
                renderSeatsList(seats, viewerSeat = 0)
            }
        )
        server?.start()

        binding.rgJokerBurnMode.setOnCheckedChangeListener { _, _ ->
            server?.updateBurnMode(getSelectedBurnMode().code)
        }

        binding.btnSwap12.setOnClickListener {
            server?.swapGuestSeats(1, 2)
            it.announceForAccessibility("جایگاه دو و سه جابه‌جا شد")
        }
        binding.btnSwap23.setOnClickListener {
            server?.swapGuestSeats(2, 3)
            it.announceForAccessibility("جایگاه سه و چهار جابه‌جا شد")
        }
        binding.btnRandomTeams.setOnClickListener {
            server?.randomizeTeams()
            it.announceForAccessibility("تیم‌بندی تصادفی انجام شد")
        }
    }

    private fun setupClientMode() {
        binding.hostSettingsPanel.visibility = View.GONE
        binding.hostTeamPanel.visibility = View.GONE
        binding.clientJoinPanel.visibility = View.VISIBLE
        binding.btnStartMatch.isEnabled = false
        binding.tvConnectionInfo.text = "به وای‌فای هات‌اسپات میزبان وصل شوید و نشانی IP را بزنید:"
        binding.tvPlayersList.text = "در انتظار اتصال به میزبان..."

        val myProfile = PlayerProfilePrefs(requireContext()).load()

        binding.btnConnectHost.setOnClickListener {
            val ip = binding.etHostIp.text.toString().trim()
            client?.disconnect()
            client = LocalGameClient(
                profile = myProfile,
                onConnected = {
                    binding.tvPlayersList.text = "متصل شد! در حال دریافت فهرست بازیکنان..."
                },
                onMessageReceived = { msg ->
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
                    binding.tvPlayersList.text = "خطای اتصال: $err"
                }
            )
            client?.connect(ip)
        }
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
    }

    private fun openGameTable(burnModeCode: Int, localSeatIndex: Int, seats: List<LobbySeat>) {
        val sorted = seats.sortedBy { it.seatIndex }
        val names = ArrayList(sorted.map { it.name })
        val emojis = ArrayList(sorted.map { it.emoji })
        (requireActivity() as MainActivity).navigateTo(
            GameTableFragment.newInstance(
                burnModeCode = burnModeCode,
                localSeatIndex = localSeatIndex,
                playerNames = names,
                playerEmojis = emojis
            )
        )
    }

    override fun onVisionModeChanged(isVisionMode: Boolean) {
        val ctx = requireContext()
        val textColor = ContextCompat.getColor(ctx, if (isVisionMode) R.color.vision_text else R.color.normal_text)
        val inputBg = ContextCompat.getColor(ctx, if (isVisionMode) R.color.vision_surface else R.color.normal_surface)

        binding.tvLobbyHeader.setTextColor(textColor)
        binding.tvConnectionInfo.setTextColor(textColor)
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
        server?.stop()
        client?.disconnect()
        _binding = null
    }
}

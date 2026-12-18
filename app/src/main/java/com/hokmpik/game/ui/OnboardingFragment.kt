package com.hokmpik.game.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import com.hokmpik.game.databinding.FragmentOnboardingBinding

class OnboardingFragment : Fragment() {

    private var _binding: FragmentOnboardingBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentOnboardingBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val activity = requireActivity() as MainActivity

        binding.btnSelectNormal.setOnClickListener {
            activity.visionManager.isVisionMode = false
            activity.visionManager.isOnboardingCompleted = true
            activity.applyThemeToShell()
            activity.navigateTo(HomeFragment(), addToBackStack = false)
        }

        binding.btnSelectVision.setOnClickListener {
            activity.visionManager.isVisionMode = true
            activity.visionManager.isOnboardingCompleted = true
            activity.applyThemeToShell()
            activity.navigateTo(HomeFragment(), addToBackStack = false)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

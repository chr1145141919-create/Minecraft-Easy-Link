package com.mcel.client.gui

import com.mcel.client.McelFlow
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.multiplayer.ServerData
import net.minecraft.network.chat.Component

/**
 * 服务器密码输入界面：只在探测不到公共网络时弹出。
 * 不提供服务器名/地址输入 —— 地址来自玩家在「加入」里填的 <名字>.<端口>.mcel 或 <名字>.mcel。
 */
class McelPasswordScreen(
    val parentScreen: Screen,
    val serverData: ServerData,
    val addr: McelFlow.Address
) : Screen(Component.literal("服务器密码")) {

    private lateinit var passwordField: EditBox
    private var statusText: String = ""
    private var busy: Boolean = false

    override fun init() {
        val cx = width / 2
        val fieldY = height / 2 - 30
        passwordField = EditBox(font, cx - 100, fieldY, 200, 20, Component.literal("服务器密码"))
        passwordField.setHint(Component.literal("请输入服务器密码"))
        passwordField.setMaxLength(64)
        addRenderableWidget(passwordField)
        passwordField.setFocused(true)

        val btnY = fieldY + 28
        addRenderableWidget(
            Button.builder(Component.literal("加入")) { submit() }
                .bounds(cx - 100, btnY, 96, 20).build()
        )
        addRenderableWidget(
            Button.builder(Component.literal("返回")) { goBack() }
                .bounds(cx + 4, btnY, 96, 20).build()
        )
    }

    private fun submit() {
        if (busy) return
        val pwd = passwordField.value.trim()
        if (pwd.isEmpty()) {
            statusText = "请输入密码"
            return
        }
        busy = true
        statusText = "正在验证密码…"
        McelFlow.connectWithPassword(this, serverData, pwd)
    }

    private fun goBack() {
        minecraft?.setScreenAndShow(parentScreen)
    }

    fun setStatus(message: String) {
        statusText = message
    }

    fun setBusy(value: Boolean) {
        busy = value
    }

    override fun extractRenderState(g: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
        super.extractRenderState(g, mouseX, mouseY, delta)
        g.centeredText(font, Component.literal("该服务器需要密码"), width / 2, 24, -1)
        g.centeredText(font, Component.literal(addr.full), width / 2, 40, -6250336)
        if (statusText.isNotEmpty()) {
            g.centeredText(font, Component.literal(statusText), width / 2, height / 2 + 26, -1)
        }
    }

    override fun onClose() {
        goBack()
    }
}

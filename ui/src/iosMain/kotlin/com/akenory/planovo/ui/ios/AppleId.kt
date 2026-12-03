@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.akenory.planovo.ui.ios

import com.akenory.planovo.ui.more.AppleCredential
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCAction
import platform.AuthenticationServices.ASAuthorization
import platform.AuthenticationServices.ASAuthorizationAppleIDButton
import platform.AuthenticationServices.ASAuthorizationAppleIDButtonStyle
import platform.AuthenticationServices.ASAuthorizationAppleIDButtonTypeSignIn
import platform.AuthenticationServices.ASAuthorizationAppleIDCredential
import platform.AuthenticationServices.ASAuthorizationAppleIDProvider
import platform.AuthenticationServices.ASAuthorizationController
import platform.AuthenticationServices.ASAuthorizationControllerDelegateProtocol
import platform.AuthenticationServices.ASAuthorizationControllerPresentationContextProvidingProtocol
import platform.AuthenticationServices.ASAuthorizationErrorCanceled
import platform.AuthenticationServices.ASAuthorizationErrorUnknown
import platform.AuthenticationServices.ASAuthorizationScopeEmail
import platform.AuthenticationServices.ASAuthorizationScopeFullName
import platform.Foundation.NSError
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.UIKit.UIControlEventTouchUpInside
import platform.UIKit.UIWindow
import platform.darwin.NSObject
import platform.objc.sel_registerName

/**
 * «Войти с Apple» (шаг 12.4, ТЗ: на iPhone — Apple или код на почту). Системное окно Apple: Face ID — и готово;
 * просим имя (подпись в семье) и почту (если она уже есть у аккаунта по коду — это тот же человек). Результат —
 * в [done] один раз: подтверждение для сервера, null — человек закрыл окно, ошибка — текстом по-русски.
 * Центр входа Apple держит делегата слабой ссылкой — запрос хранит себя сам, пока не ответили ([running]).
 */
internal class AppleIdRequest(private val done: (Result<AppleCredential?>) -> Unit) :
    NSObject(),
    ASAuthorizationControllerDelegateProtocol,
    ASAuthorizationControllerPresentationContextProvidingProtocol {

    private var controller: ASAuthorizationController? = null

    fun start() {
        val request = ASAuthorizationAppleIDProvider().createRequest()
        request.requestedScopes = listOfNotNull(ASAuthorizationScopeFullName, ASAuthorizationScopeEmail)
        val c = ASAuthorizationController(authorizationRequests = listOf(request))
        c.delegate = this
        c.presentationContextProvider = this
        controller = c
        running += this
        c.performRequests()
    }

    override fun authorizationController(controller: ASAuthorizationController, didCompleteWithAuthorization: ASAuthorization) {
        val credential = didCompleteWithAuthorization.credential as? ASAuthorizationAppleIDCredential
        val token = credential?.identityToken?.let { NSString.create(data = it, encoding = NSUTF8StringEncoding)?.toString() }
        if (credential == null || token.isNullOrBlank()) {
            finish(Result.failure(IllegalStateException("Apple не прислал подтверждение — попробуйте ещё раз")))
            return
        }
        val name = credential.fullName?.let { it.givenName ?: it.familyName }?.trim()?.takeIf { it.isNotEmpty() }
        finish(Result.success(AppleCredential(token, name)))
    }

    override fun authorizationController(controller: ASAuthorizationController, didCompleteWithError: NSError) {
        finish(
            when (didCompleteWithError.code) {
                ASAuthorizationErrorCanceled -> Result.success(null)
                ASAuthorizationErrorUnknown -> Result.failure(
                    IllegalStateException("Вход с Apple не удался. Проверьте, что на iPhone выполнен вход в Apple ID (Настройки → ваше имя)"),
                )
                else -> Result.failure(IllegalStateException("Вход с Apple не удался: ${didCompleteWithError.localizedDescription}"))
            },
        )
    }

    override fun presentationAnchorForAuthorizationController(controller: ASAuthorizationController): UIWindow? = keyWindow()

    private fun finish(result: Result<AppleCredential?>) {
        controller = null
        running -= this
        done(result)
    }
}

/** Запросы входа, на которые Apple ещё не ответил (чтобы их не собрал сборщик мусора). */
private val running = mutableSetOf<AppleIdRequest>()

/** Касание системной кнопки Apple → [action] (UIKit держит цель слабой ссылкой — её хранит экран). */
internal class AppleButtonTap : NSObject() {
    var action: () -> Unit = {}

    @ObjCAction
    fun tap() {
        action()
    }
}

/** Системная кнопка «Вход с Apple»: на светлой бумаге — чёрная, на тёмной — белая (как велит Apple). */
internal fun appleIdButton(dark: Boolean, tap: AppleButtonTap): ASAuthorizationAppleIDButton {
    val style = if (dark) ASAuthorizationAppleIDButtonStyle.ASAuthorizationAppleIDButtonStyleWhite else ASAuthorizationAppleIDButtonStyle.ASAuthorizationAppleIDButtonStyleBlack
    val button = ASAuthorizationAppleIDButton(authorizationButtonType = ASAuthorizationAppleIDButtonTypeSignIn, authorizationButtonStyle = style)
    button.cornerRadius = 10.0
    button.addTarget(tap, action = sel_registerName("tap"), forControlEvents = UIControlEventTouchUpInside)
    return button
}

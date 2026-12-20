package br.com.wdc.store.nativeui.web.views

import br.com.wdc.store.i18n.*
import br.com.wdc.store.nativeui.web.util.messages
import br.com.wdc.store.nativeui.web.util.show
import br.com.wdc.store.design.StoreTokens
import br.com.wdc.store.nativeui.web.bridge.ScopeProps
import br.com.wdc.store.nativeui.web.bridge.safeCall
import br.com.wdc.store.nativeui.web.bridge.useScope
import br.com.wdc.store.nativeui.web.theme.StoreColors
import br.com.wdc.store.presentation.presenter.open.login.LoginScope
import mui.icons.material.LocalMall
import mui.material.Alert
import mui.material.Avatar
import mui.material.Box
import mui.material.Button
import mui.material.ButtonVariant
import mui.material.Card
import mui.material.CardContent
import mui.material.CircularProgress
import mui.material.Size
import mui.material.Stack
import mui.material.StackDirection
import mui.material.TextField
import mui.material.Typography
import mui.material.styles.TypographyVariant
import mui.system.responsive
import mui.system.sx
import react.FC
import react.ReactNode
import react.useRef
import react.dom.events.KeyboardEventHandler
import react.dom.events.MouseEventHandler
import react.dom.html.ReactHTML.form
import web.cssom.*
import web.html.HTMLButtonElement
import web.html.HTMLDivElement
import web.html.HTMLInputElement

val LoginView = FC<ScopeProps<LoginScope>> { props ->
    val scope = useScope(props.scope)

    // The fields are uncontrolled: typing repaints nothing, and the values are read on submit
    val userNameRef = useRef<HTMLInputElement>(null)
    val passwordRef = useRef<HTMLInputElement>(null)

    val emitOnEnter: () -> Unit = {
        val userName = userNameRef.current?.value ?: ""
        val password = passwordRef.current?.value ?: ""
        safeCall {
            scope.setSilently(scope::userName, userName)
            scope.setSilently(scope::password, password)
            scope.onEnter()
        }
    }

    val onEnterClick: MouseEventHandler<HTMLButtonElement> = { emitOnEnter() }

    val onPasswordKeyDown: KeyboardEventHandler<HTMLDivElement> = { e ->
        if (e.key == "Enter") {
            e.preventDefault()
            emitOnEnter()
        }
    }

    val loading = scope.loading

    // Full-screen gradient background
    Box {
        sx {
            display = Display.flex
            alignItems = AlignItems.center
            justifyContent = JustifyContent.center
            minHeight = 100.vh
            background = "linear-gradient(180deg, ${StoreColors.Primary} 0%, ${StoreColors.PrimaryContainer} 100%)".unsafeCast<Background>()
        }

        Card {
            sx {
                width = 400.px
                borderRadius = StoreTokens.Radius.Md.px
                boxShadow = "0px 2px 8px rgba(0,0,0,0.12)".unsafeCast<BoxShadow>()
            }

            CardContent {
                sx { padding = StoreTokens.Spacing.Xl.px }

                // Use a form with autocomplete off to prevent all password managers
                form {
                    asDynamic().autoComplete = "off"
                    asDynamic().onSubmit = { e: dynamic -> e.preventDefault() }

                Stack {
                    direction = responsive(StackDirection.column)
                    spacing = responsive(2)
                    sx { alignItems = AlignItems.center }

                    // Logo
                    Avatar {
                        sx {
                            width = 72.px
                            height = 72.px
                            backgroundColor = StoreColors.Primary.unsafeCast<BackgroundColor>()
                            borderRadius = StoreTokens.Radius.Lg.px
                        }
                        LocalMall { sx { fontSize = 40.px } }
                    }

                    Box {
                        sx {
                            position = Position.relative
                        }
                        Typography {
                            variant = TypographyVariant.h5
                            sx { fontWeight = FontWeight.bold }
                            +messages.commonAppName()
                        }
                        Typography {
                            variant = TypographyVariant.caption
                            sx {
                                position = Position.absolute
                                bottom = (-10).px
                                right = 0.px
                                color = StoreColors.OnSurfaceVariant.unsafeCast<Color>()
                                opacity = number(0.5)
                                fontSize = 10.px
                            }
                            +"native"
                        }
                    }

                    Typography {
                        variant = TypographyVariant.body2
                        sx { color = StoreColors.OnSurfaceVariant.unsafeCast<Color>(); textAlign = TextAlign.center }
                        +messages.loginSubtitle()
                    }

                    // Username
                    TextField {
                        fullWidth = true
                        label = ReactNode(messages.loginUsername())
                        inputRef = userNameRef
                        defaultValue = scope.userName ?: ""
                        disabled = loading
                        asDynamic().autoComplete = "username"
                    }

                    // Password: a real password field, so screen readers don't read it and password managers fill it
                    TextField {
                        fullWidth = true
                        label = ReactNode(messages.loginPassword())
                        inputRef = passwordRef
                        defaultValue = scope.password ?: ""
                        asDynamic().type = "password"
                        asDynamic().autoComplete = "current-password"
                        disabled = loading
                        onKeyDown = onPasswordKeyDown
                    }

                    // Error message
                    val errorMessage = scope.error?.message?.let(messages::show)
                    if (!errorMessage.isNullOrBlank()) {
                        Alert {
                            severity = "error"
                            sx { width = 100.pct; borderRadius = StoreTokens.Radius.Sm.px }
                            +errorMessage
                        }
                    }

                    // Login button
                    Button {
                        fullWidth = true
                        variant = ButtonVariant.contained
                        disabled = loading
                        asDynamic().type = "button"
                        onClick = onEnterClick
                        sx {
                            height = 48.px
                            borderRadius = StoreTokens.Radius.Md.px
                            fontWeight = FontWeight.bold
                            fontSize = StoreTokens.FontSize.BodyLarge.px
                            textTransform = None.none
                        }

                        if (loading) {
                            CircularProgress {
                                size = Size.small
                                sx { color = NamedColor.white.unsafeCast<Color>() }
                            }
                        } else {
                            +messages.loginSignIn()
                        }
                    }
                }

                } // form
            }
        }
    }
}

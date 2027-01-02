import React from 'react'
import * as ReactDOM from 'react-dom/client'
import CssBaseline from '@mui/material/CssBaseline'
import { ThemeProvider, createTheme } from '@mui/material/styles'

import bridge, { BrowserEmitter } from 'wdc-cube-kotlin-remote-bridge-react'

import { Colors, FontFamily } from './theme'
import { StoreTokens } from './tokens'
import { languageLoaded, messages } from './i18n'

import BrowserView from './views/BrowserView'
import RootView from './views/RootView'
import LoginView from './views/LoginView'
import RestrictedView from './views/HomeView'
import CartView, { CartItemView } from './views/CartView'
import ReceiptView from './views/ReceiptView'
import ProductView from './views/ProductView'
import ProductsPanel from './views/home/ProductsPanel'
import PurchasesPanel from './views/home/PurchasesPanel'
import { AlertView, ConfirmView } from './views/DialogViews'
import { RootEmitter } from './generated/contract/presenter/RootScope'
import { LoginEmitter } from './generated/contract/presenter/open/login/LoginScope'
import {
  HomeEmitter,
  ProductsPanelEmitter,
  PurchasesPanelEmitter,
} from './generated/contract/presenter/restricted/home/HomeScope'
import { CartEmitter, CartItemEmitter } from './generated/contract/presenter/restricted/cart/CartScope'
import { ReceiptEmitter } from './generated/contract/presenter/restricted/receipt/ReceiptScope'
import { ProductEmitter } from './generated/contract/presenter/restricted/products/ProductScope'
import { AlertEmitter, ConfirmEmitter } from './generated/contract/br/com/wdc/framework/cube/Dialogs'

const theme = createTheme({
  palette: {
    primary: { main: Colors.Primary, contrastText: Colors.OnPrimary },
    secondary: { main: Colors.Secondary, contrastText: Colors.OnSecondary },
    error: { main: Colors.Error },
    background: { default: Colors.Background, paper: Colors.Surface },
  },
  typography: {
    fontFamily: FontFamily,
  },
  components: {
    MuiButton: {
      styleOverrides: {
        root: { textTransform: 'none', borderRadius: StoreTokens.radius.md },
      },
    },
    MuiCard: {
      styleOverrides: {
        root: { borderRadius: StoreTokens.radius.sm },
      },
    },
  },
})

/** Configures the bridge, registers the views and draws the page, once the texts of the user's language are here. */
function start(): void {
  // what this page keeps in the browser for the application, apart from the other pages of the same origin, and the
  // bridge's own alerts (a page older than the host, a session taken over by another tab, a page that cannot make the
  // key of its connection) in the user's language too
  bridge.configure('store.react:', {
    outdatedMessage: messages.text('connection.outdatedPage'),
    takenOverMessage: messages.text('connection.replacedPage'),
    insecureMessage: messages.text('connection.insecurePage'),
  })

  // each view under its scope's emitter, which names the scope and gives the view its state and events
  bridge.register(BrowserEmitter, BrowserView)
  bridge.register(RootEmitter, RootView)
  bridge.register(LoginEmitter, LoginView)
  bridge.register(HomeEmitter, RestrictedView)
  bridge.register(CartEmitter, CartView)
  bridge.register(CartItemEmitter, CartItemView)
  bridge.register(ReceiptEmitter, ReceiptView)
  bridge.register(ProductEmitter, ProductView)
  bridge.register(ProductsPanelEmitter, ProductsPanel)
  bridge.register(PurchasesPanelEmitter, PurchasesPanel)
  bridge.register(ConfirmEmitter, ConfirmView)
  bridge.register(AlertEmitter, AlertView)

  const domContainer = document.querySelector('#root')
  if (domContainer) {
    const root = ReactDOM.createRoot(domContainer)
    root.render(
      <ThemeProvider theme={theme}>
        <CssBaseline />
        {bridge.createBrowserView()}
      </ThemeProvider>,
    )
  }
}

// a language whose file does not come shows the default language's texts rather than no page
void languageLoaded
  .catch((caught: unknown) => console.error('The texts of the language did not load', caught))
  .then(start)

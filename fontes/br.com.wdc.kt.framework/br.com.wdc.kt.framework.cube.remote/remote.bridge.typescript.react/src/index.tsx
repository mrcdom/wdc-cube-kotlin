// Public entry of wdc-cube-kotlin-remote-bridge-react: the React bindings of wdc-cube-kotlin-remote-bridge.
export { default } from './Bridge.js'
export type { IViewFactory, ViewComponent, ViewProps } from './types.js'
export { BaseViewClass, BasePanelClass } from './ViewClasses.js'

// What a React shell needs from the protocol's client, so it imports a single package.
export {
  BROWSER_VID,
  BROWSER_VSID,
  CLIENT_ALERT_ID,
  ON_ALERT_OK,
  OUTDATED_MESSAGE,
  ViewBinding,
} from 'wdc-cube-kotlin-remote-bridge'
export type { BridgeOptions, BrowserAlert, BrowserScope } from 'wdc-cube-kotlin-remote-bridge'

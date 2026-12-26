// Public entry of wdc-cube-kotlin-remote-bridge: the remote Cube protocol's client, with no UI technology.
export { browserLocale, ScopeCoordinator } from './ScopeCoordinator.js'
export type { BridgeOptions, ClientLocale, DecipheredStorageEntry, StopReason } from './ScopeCoordinator.js'
export { PATCH, ViewBinding } from './ViewBinding.js'
export type { ViewGarbageCollector } from './ViewGarbageCollector.js'
export { DataSecurity } from './DataSecurity.js'
export type { ClientStorage } from './ClientStorage.js'
export { BRIDGE_SESSION_KEYS, RELOADED_KEY, SESSION_ID_KEY } from './ClientStorage.js'
export {
  BROWSER_VID,
  BROWSER_VSID,
  CLIENT_ALERT_ID,
  INSECURE_MESSAGE,
  ON_ALERT_OK,
  ON_HISTORY_CHANGE,
  ON_KEEP_ALIVE,
  ON_START,
  OUTDATED_MESSAGE,
  PROTOCOL_VERSION,
  TAKEN_OVER_MESSAGE,
} from './constants.js'
export type { BrowserAlert, BrowserScope, FormMapType } from './types.js'
export type { EmitterClass, StateOf } from './Emitter.js'
export { ClientFiles, FILE_PIECE, fileFrame } from './ClientFiles.js'
export type { ChosenFile, DownloadValue, FileProgress, FileRequest } from './ClientFiles.js'

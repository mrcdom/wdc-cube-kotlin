package br.com.wdc.store.test.mock.viewimpl

import br.com.wdc.framework.cube.AlertScope
import br.com.wdc.framework.cube.ConfirmScope
import br.com.wdc.store.test.mock.StoreApplicationMock

/** The question on screen; the tests answer it through [StoreApplicationMock.answer]. */
class ConfirmViewMock(app: StoreApplicationMock, scope: ConfirmScope<*>) : AbstractViewMock<ConfirmScope<*>>(app, scope)

/** The notice on screen; the tests close it through [StoreApplicationMock.closeAlert]. */
class AlertViewMock(app: StoreApplicationMock, scope: AlertScope<*>) : AbstractViewMock<AlertScope<*>>(app, scope)

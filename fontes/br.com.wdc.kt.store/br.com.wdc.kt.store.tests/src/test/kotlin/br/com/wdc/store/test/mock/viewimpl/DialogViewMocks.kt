package br.com.wdc.store.test.mock.viewimpl

import br.com.wdc.framework.cube.AlertScope
import br.com.wdc.framework.cube.ConfirmScope
import br.com.wdc.store.test.mock.RootPresenterMock

/** The question on screen; the tests answer it through [RootPresenterMock.answer]. */
class ConfirmViewMock(app: RootPresenterMock, scope: ConfirmScope<*>) : AbstractViewMock<ConfirmScope<*>>(app, scope)

/** The notice on screen; the tests close it through [RootPresenterMock.closeAlert]. */
class AlertViewMock(app: RootPresenterMock, scope: AlertScope<*>) : AbstractViewMock<AlertScope<*>>(app, scope)

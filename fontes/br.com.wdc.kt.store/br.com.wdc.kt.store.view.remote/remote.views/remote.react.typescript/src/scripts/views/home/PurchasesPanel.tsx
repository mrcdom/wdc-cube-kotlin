import React from 'react'
import Box from '@mui/material/Box'
import Card from '@mui/material/Card'
import CardActionArea from '@mui/material/CardActionArea'
import CardContent from '@mui/material/CardContent'
import Chip from '@mui/material/Chip'
import Divider from '@mui/material/Divider'
import IconButton from '@mui/material/IconButton'
import Stack from '@mui/material/Stack'
import Typography from '@mui/material/Typography'
import ChevronLeftIcon from '@mui/icons-material/ChevronLeft'
import ChevronRightIcon from '@mui/icons-material/ChevronRight'
import Inventory2Icon from '@mui/icons-material/Inventory2'
import { BaseViewClass, BasePanelClass, type ViewProps } from 'wdc-cube-kotlin-remote-bridge-react'
import {
  PurchasesPanelEmitter,
  type PurchasesPanelState,
} from '@root/generated/contract/presenter/restricted/home/HomeScope'
import type { PurchaseInfo } from '@root/generated/contract/presenter/restricted/home/structs/PurchaseInfo'
import * as NumberUtils from '@root/utils/NumberUtils'
import * as DateUtils from '@root/utils/DateUtils'
import { Colors, toPx } from '@root/theme'
import { StoreTokens } from '@root/tokens'
import { messages } from '@root/i18n'

const ITEM_HEIGHT_PX = 76

// :: View

class PurchasesPanelClass extends BaseViewClass<ViewProps, PurchasesPanelState> {
  readonly send = new PurchasesPanelEmitter(this)
  totalPages!: number
  private resizeHandler: (() => void) | null = null
  private resizeTimer: number | null = null
  private listRef = React.createRef<HTMLDivElement>()

  private computePageSize = () => {
    const el = this.listRef.current
    if (!el) return
    const containerHeight = el.clientHeight
    if (containerHeight <= 0) return
    let itemHeight = ITEM_HEIGHT_PX
    const firstItem = el.querySelector('[data-purchase-item]') as HTMLElement | null
    if (firstItem && firstItem.offsetHeight > 0) {
      const style = getComputedStyle(firstItem)
      itemHeight = firstItem.offsetHeight + parseFloat(style.marginTop) + parseFloat(style.marginBottom)
    }
    const capacity = Math.max(1, Math.floor(containerHeight / itemHeight))
    this.send.onItemSizeCapacityChanged(capacity)
  }

  private onResize = () => {
    if (this.resizeTimer != null) clearTimeout(this.resizeTimer)
    this.resizeTimer = window.setTimeout(this.computePageSize, 150)
  }

  override render({ className }: ViewProps, initial?: boolean): React.ReactNode {
    const { scope } = this
    const pageSize = Math.max(1, scope.pageSize ?? 0)
    this.totalPages = Math.max(1, Math.ceil((scope.totalCount ?? 0) / pageSize))

    if (initial && !this.resizeHandler) {
      this.resizeHandler = this.onResize
      requestAnimationFrame(this.computePageSize)
      window.addEventListener('resize', this.onResize)
    }

    return (
      <Box className={className} sx={{ p: 1.5, display: 'flex', flexDirection: 'column', height: '100%' }}>
        {/* Section header */}
        <Stack direction="row" sx={{ justifyContent: 'space-between', alignItems: 'center', mb: 1.5 }}>
          <Typography variant="h6" sx={{ fontWeight: 'bold' }}>
            {messages.text('home.history')}
          </Typography>
          {(scope.totalCount ?? 0) > 0 && (
            <Box
              sx={{ bgcolor: Colors.SecondaryContainer, borderRadius: toPx(StoreTokens.radius.sm), px: 2, py: 0.75 }}
            >
              <Typography variant="caption" sx={{ color: Colors.OnPrimaryContainer }}>
                {messages.text(scope.totalCount === 1 ? 'home.itemCountOne' : 'home.itemCountOther', {
                  count: scope.totalCount,
                })}
              </Typography>
            </Box>
          )}
        </Stack>

        <Divider sx={{ mb: 1.5 }} />

        {/* Purchase list */}
        <Box ref={this.listRef} sx={{ flex: '1 1 auto', overflow: 'hidden' }}>
          {(scope.purchases ?? []).length === 0 ? (
            scope.totalCount === 0 && (
              <Box
                sx={{ display: 'flex', flexDirection: 'column', alignItems: 'center', justifyContent: 'center', p: 6 }}
              >
                <Inventory2Icon sx={{ fontSize: 48, color: Colors.OnSurfaceVariant }} />
                <Typography variant="body1" sx={{ mt: 1, color: Colors.OnSurfaceVariant }}>
                  {messages.text('home.noPurchases')}
                </Typography>
              </Box>
            )
          ) : (
            <Stack direction="column" spacing={1}>
              {(scope.purchases ?? []).map((purchase) => (
                <PurchaseItemRow key={purchase.id} vsid={this.vsid} purchase={purchase} />
              ))}
            </Stack>
          )}
        </Box>

        {/* Pagination */}
        {(scope.totalCount ?? 0) > (scope.pageSize ?? 0) && (scope.pageSize ?? 0) > 0 && (
          <Stack direction="row" spacing={2} sx={{ justifyContent: 'center', alignItems: 'center', mt: 1 }}>
            <IconButton disabled={(scope.page ?? 0) <= 0} onClick={this.emitPreviousPage}>
              <ChevronLeftIcon />
            </IconButton>
            <Typography variant="body2" sx={{ fontWeight: 'bold' }}>
              {messages.text('home.pageOf', { page: (scope.page ?? 0) + 1, pages: this.totalPages })}
            </Typography>
            <IconButton disabled={(scope.page ?? 0) >= this.totalPages - 1} onClick={this.emitNextPage}>
              <ChevronRightIcon />
            </IconButton>
          </Stack>
        )}
      </Box>
    )
  }

  // :: Emissors

  readonly emitPageChange = (page: number) => {
    this.send.onPageChange(page)
  }

  readonly emitNextPage = () => {
    this.emitPageChange((this.scope.page ?? 0) + 1)
  }

  readonly emitPreviousPage = () => {
    this.emitPageChange((this.scope.page ?? 0) - 1)
  }
}

export default BaseViewClass.FC(PurchasesPanelClass, PurchasesPanelEmitter.CLASS_ID)

// :: Internal - PurchaseItemRow

type PurchaseItemRowProps = {
  vsid: string
  purchase: PurchaseInfo
}

class PurchaseItemRowClass extends BasePanelClass<PurchaseItemRowProps> {
  vsid!: string
  purchase!: PurchaseInfo
  /** The events of the panel's scope: each row sends them on the panel's view. */
  readonly send = new PurchasesPanelEmitter(this)

  override render({ vsid, purchase }: PurchaseItemRowProps): React.ReactNode {
    this.vsid = vsid
    this.purchase = purchase

    return (
      <Card
        data-purchase-item
        elevation={0}
        sx={{ borderRadius: toPx(StoreTokens.radius.sm), bgcolor: Colors.SurfaceVariant50 }}
      >
        <CardActionArea onClick={this.emitOpenReceipt}>
          <CardContent sx={{ p: '14px !important' }}>
            <Stack direction="row" sx={{ justifyContent: 'space-between', alignItems: 'center' }}>
              <Box sx={{ flex: '1 1 0', minWidth: 0, overflow: 'hidden' }}>
                <Typography variant="caption" sx={{ color: Colors.OnSurfaceVariant }}>
                  {DateUtils.formatDate(purchase.date)}
                </Typography>
                <Typography variant="body2" noWrap sx={{ fontWeight: 'normal' }}>
                  {(purchase.items ?? []).join(', ')}
                </Typography>
              </Box>
              <Chip
                label={`$${NumberUtils.format(purchase.total)}`}
                size="small"
                sx={{
                  bgcolor: Colors.PriceBackground,
                  color: Colors.PriceColor,
                  fontWeight: 'bold',
                  borderRadius: toPx(StoreTokens.radius.sm),
                  ml: 1,
                }}
              />
            </Stack>
          </CardContent>
        </CardActionArea>
      </Card>
    )
  }

  readonly emitOpenReceipt = () => {
    this.send.onOpenReceipt(this.purchase.id)
  }
}

const PurchaseItemRow = BasePanelClass.FC(PurchaseItemRowClass)

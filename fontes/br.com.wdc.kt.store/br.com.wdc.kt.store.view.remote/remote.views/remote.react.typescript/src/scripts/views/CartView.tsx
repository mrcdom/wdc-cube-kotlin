import React from 'react'
import Alert from '@mui/material/Alert'
import Box from '@mui/material/Box'
import Button from '@mui/material/Button'
import Card from '@mui/material/Card'
import CardContent from '@mui/material/CardContent'
import Divider from '@mui/material/Divider'
import IconButton from '@mui/material/IconButton'
import Paper from '@mui/material/Paper'
import Stack from '@mui/material/Stack'
import Typography from '@mui/material/Typography'
import AddIcon from '@mui/icons-material/Add'
import ArrowBackIcon from '@mui/icons-material/ArrowBack'
import RemoveIcon from '@mui/icons-material/Remove'
import ShoppingCartIcon from '@mui/icons-material/ShoppingCart'
import bridge, { BaseViewClass, type ViewProps } from 'wdc-cube-kotlin-remote-bridge-react'
import {
  CartEmitter,
  CartItemEmitter,
  type CartItemState,
  type CartState,
} from '@root/generated/contract/presenter/restricted/cart/CartScope'
import * as NumberUtils from '@root/utils/NumberUtils'
import { Colors, toPx } from '@root/theme'
import { StoreTokens } from '@root/tokens'
import { messages, translate } from '@root/i18n'

// :: View

class CartViewClass extends BaseViewClass<ViewProps, CartState> {
  readonly send = new CartEmitter(this)

  override render() {
    const { scope } = this
    const rowsViewIds = scope.rowsViewIds ?? []

    return (
      <Box sx={{ display: 'flex', justifyContent: 'center', p: '16px 10px 16px 16px' }}>
        <Box sx={{ maxWidth: 700, width: '100%', display: 'flex', flexDirection: 'column' }}>
          {/* Title */}
          <Stack direction="row" spacing={1} sx={{ alignItems: 'center', mb: 1.5 }}>
            <ShoppingCartIcon sx={{ fontSize: 28 }} />
            <Typography
              variant="h5"
              sx={{ fontWeight: StoreTokens.fontWeight.medium, fontSize: StoreTokens.fontSize.display }}
            >
              {messages.text('cart.title')}
            </Typography>
          </Stack>

          <Divider />

          {/* Error message */}
          {scope.error?.message && (
            <Alert severity="error" sx={{ mt: 1.5, borderRadius: toPx(StoreTokens.radius.sm) }}>
              {translate(scope.error?.message)}
            </Alert>
          )}

          {rowsViewIds.length === 0 ? (
            /* Empty state */
            <Box
              sx={{
                display: 'flex',
                flexDirection: 'column',
                alignItems: 'center',
                justifyContent: 'center',
                flex: '1 1 0',
                p: 6,
              }}
            >
              <ShoppingCartIcon sx={{ fontSize: 48, color: Colors.OnSurfaceVariant }} />
              <Typography variant="h6" sx={{ mt: 2, color: Colors.OnSurfaceVariant }}>
                {messages.text('cart.empty')}
              </Typography>
              <Typography variant="body2" sx={{ mt: 1, color: Colors.OnSurfaceVariant, opacity: 0.7 }}>
                {messages.text('cart.emptyHint')}
              </Typography>
            </Box>
          ) : (
            /* Cart items */
            <Box sx={{ mt: 1.5, mr: -0.75 }}>
              <Stack direction="column" spacing={1}>
                {rowsViewIds.map((rowViewId) => (
                  <React.Fragment key={rowViewId}>{bridge.createView(rowViewId)}</React.Fragment>
                ))}
              </Stack>
            </Box>
          )}

          {/* Total section */}
          {rowsViewIds.length > 0 && (
            <>
              <Divider sx={{ mt: 1, mb: 1 }} />
              <Stack direction="row" spacing={1} sx={{ justifyContent: 'flex-end', alignItems: 'center' }}>
                <Typography variant="subtitle1" sx={{ color: Colors.OnSurfaceVariant }}>
                  {messages.text('cart.total')}
                </Typography>
                <Box sx={{ bgcolor: Colors.PriceBackground, borderRadius: '10px', px: 1.75, py: 0.75 }}>
                  <Typography variant="h6" sx={{ fontWeight: 'bold', fontSize: 22, color: Colors.PriceColor }}>
                    ${NumberUtils.format(scope.total ?? 0)}
                  </Typography>
                </Box>
              </Stack>
            </>
          )}

          {/* Action buttons */}
          <Stack direction="row" spacing={2} sx={{ justifyContent: 'flex-end', mt: 2 }}>
            <Button
              variant="outlined"
              onClick={this.emitClickVoltar}
              sx={{ borderRadius: toPx(StoreTokens.radius.md), height: 48, textTransform: 'none' }}
              startIcon={<ArrowBackIcon />}
            >
              {messages.text('cart.continueShopping')}
            </Button>
            {rowsViewIds.length > 0 && (
              <Button
                variant="contained"
                onClick={this.emitClickFinalizar}
                sx={{
                  borderRadius: toPx(StoreTokens.radius.md),
                  height: 48,
                  textTransform: 'none',
                  fontWeight: 'bold',
                  fontSize: StoreTokens.fontSize.bodyLarge,
                  bgcolor: Colors.PriceColor,
                }}
              >
                {messages.text('cart.checkout')}
              </Button>
            )}
          </Stack>
        </Box>
      </Box>
    )
  }

  // :: Emissors

  readonly emitClickFinalizar = () => {
    this.send.onBuy()
  }

  readonly emitClickVoltar = () => {
    this.send.onOpenProducts()
  }
}

export default BaseViewClass.FC(CartViewClass, CartEmitter.CLASS_ID)

// :: CartItemView: one row of the cart, a view of its own

class CartItemViewClass extends BaseViewClass<ViewProps, CartItemState> {
  readonly send = new CartItemEmitter(this)

  override render() {
    const { scope } = this

    return (
      <Card elevation={0} sx={{ borderRadius: toPx(StoreTokens.radius.sm), bgcolor: Colors.SurfaceVariant40 }}>
        <CardContent sx={{ p: 2 }}>
          <Stack direction="row" spacing={2} sx={{ alignItems: 'center' }}>
            {/* Product info */}
            <Box sx={{ flex: '1 1 0' }}>
              <Typography
                variant="body2"
                noWrap
                sx={{ fontWeight: StoreTokens.fontWeight.medium, fontSize: StoreTokens.fontSize.body }}
              >
                {scope.name}
              </Typography>
              <Typography variant="body2" sx={{ fontWeight: StoreTokens.fontWeight.medium, color: Colors.PriceColor }}>
                ${NumberUtils.format(scope.price ?? 0)}
              </Typography>
            </Box>

            {/* Quantity controls */}
            <Paper
              elevation={0}
              sx={{
                borderRadius: '10px',
                bgcolor: Colors.SurfaceVariant,
                display: 'flex',
                alignItems: 'center',
                px: 0.5,
              }}
            >
              <IconButton
                size="small"
                onClick={this.emitDecrement}
                sx={{ bgcolor: Colors.SecondaryContainer, width: 32, height: 32 }}
              >
                <RemoveIcon sx={{ fontSize: 16 }} />
              </IconButton>
              <Typography variant="subtitle1" sx={{ fontWeight: 'bold', px: 1.75 }}>
                {scope.quantity}
              </Typography>
              <IconButton
                size="small"
                onClick={this.emitIncrement}
                sx={{ bgcolor: Colors.SecondaryContainer, width: 32, height: 32 }}
              >
                <AddIcon sx={{ fontSize: 16 }} />
              </IconButton>
            </Paper>

            {/* Remove button */}
            <Button
              variant="text"
              color="error"
              onClick={this.emitRemove}
              sx={{ fontWeight: 'normal', fontSize: StoreTokens.fontSize.caption, textTransform: 'none' }}
            >
              {messages.text('cart.remove')}
            </Button>
          </Stack>
        </CardContent>
      </Card>
    )
  }

  readonly emitRemove = () => {
    this.send.onRemove()
  }

  readonly emitIncrement = () => {
    this.send.onModifyQuantity((this.scope.quantity ?? 0) + 1)
  }

  readonly emitDecrement = () => {
    const quantity = this.scope.quantity ?? 0
    if (quantity > 1) {
      this.send.onModifyQuantity(quantity - 1)
    }
  }
}

export const CartItemView = BaseViewClass.FC(CartItemViewClass, CartItemEmitter.CLASS_ID)

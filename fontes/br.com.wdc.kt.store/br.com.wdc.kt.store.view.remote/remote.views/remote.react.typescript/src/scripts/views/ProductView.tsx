import React from 'react'
import Alert from '@mui/material/Alert'
import Box from '@mui/material/Box'
import Button from '@mui/material/Button'
import CircularProgress from '@mui/material/CircularProgress'
import Divider from '@mui/material/Divider'
import IconButton from '@mui/material/IconButton'
import Paper from '@mui/material/Paper'
import Stack from '@mui/material/Stack'
import TextField from '@mui/material/TextField'
import Typography from '@mui/material/Typography'
import AddIcon from '@mui/icons-material/Add'
import AddShoppingCartIcon from '@mui/icons-material/AddShoppingCart'
import ArrowBackIcon from '@mui/icons-material/ArrowBack'
import RemoveIcon from '@mui/icons-material/Remove'
import bridge, { BaseViewClass, type ViewProps } from 'wdc-cube-remote-bridge-react'
import * as NumberUtils from '@root/utils/NumberUtils'
import * as EndpointUtils from '@root/utils/EndpointUtils'
import { Colors, toPx } from '@root/theme'
import { StoreTokens } from '@root/tokens'
import { messages, translate, type ScopeMessage } from '@root/i18n'

// :: Actions

const ON_OPEN_PRODUCTS = 1
const ON_ADD_TO_CART = 2
const ON_CHANGE_PRICE = 3

// :: Types

type Product = {
  id: number
  name: string
  description: string
  price: number
}

const DefaultProduct: Product = {
  id: -1,
  name: '',
  description: '',
  price: 0,
}

// :: View

export type ProductScope = {
  product: Product
  quantity: number
  errorMessage?: ScopeMessage
  /** Whether the signed-in user may change the price: the screen offers it; the server checks it again. */
  priceEditable?: boolean
}

function stripHtml(html: string): string {
  return html
    .replace(/<br\s*\/?>/gi, '\n')
    .replace(/<li>/gi, '\n• ')
    .replace(/<[^>]+>/g, '')
    .replace(/&amp;/g, '&')
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"')
    .replace(/&nbsp;/g, ' ')
    .replace(/\n{3,}/g, '\n\n')
    .trim()
}

class ProductViewClass extends BaseViewClass<ViewProps, ProductScope> {
  /** The price being typed: client-side state, sent as `p.price` with "Change Price". */
  private newPrice = ''

  override render() {
    const { scope } = this
    const quantity = (scope.quantity = scope.quantity ?? 1)
    const product = scope.product ?? DefaultProduct

    if (product.id === -1) {
      return (
        <Stack direction="column" spacing={2} sx={{ alignItems: 'center', p: 6 }}>
          <CircularProgress />
          <Typography variant="body2" sx={{ color: Colors.OnSurfaceVariant }}>
            {messages.text('product.loading')}
          </Typography>
        </Stack>
      )
    }

    const cleanDesc = product.description ? stripHtml(product.description) : ''

    return (
      <Box sx={{ display: 'flex', justifyContent: 'center', p: '16px 10px 16px 16px' }}>
        <Box sx={{ maxWidth: 600, width: '100%' }}>
          <Stack direction="column" spacing={2}>
            {/* Error message */}
            {scope.errorMessage && (
              <Alert severity="error" sx={{ borderRadius: toPx(StoreTokens.radius.sm) }}>
                {translate(scope.errorMessage)}
              </Alert>
            )}

            {/* Product name */}
            <Typography variant="h4" sx={{ fontWeight: 'bold' }}>
              {product.name}
            </Typography>

            <Divider />

            {/* Description */}
            {cleanDesc && (
              <Paper
                elevation={0}
                sx={{ p: 2, borderRadius: toPx(StoreTokens.radius.sm), bgcolor: Colors.SurfaceVariant50 }}
              >
                <Typography
                  variant="body1"
                  sx={{ color: Colors.OnSurfaceVariant, lineHeight: '24px', whiteSpace: 'pre-wrap' }}
                >
                  {cleanDesc}
                </Typography>
              </Paper>
            )}

            {/* Price + quantity + image row */}
            <Stack direction="row" spacing={3} sx={{ alignItems: 'center' }}>
              {/* Left: price + quantity */}
              <Stack direction="column" spacing={2} sx={{ flex: '1 1 0' }}>
                {/* Price */}
                <Box
                  sx={{
                    bgcolor: Colors.PriceBackground,
                    borderRadius: toPx(StoreTokens.radius.md),
                    py: 1.5,
                    textAlign: 'center',
                  }}
                >
                  <Typography
                    variant="body1"
                    sx={{
                      color: Colors.PriceColor,
                      fontWeight: StoreTokens.fontWeight.medium,
                      fontSize: StoreTokens.fontSize.bodyLarge,
                    }}
                  >
                    ${NumberUtils.format(product.price)}
                  </Typography>
                </Box>

                {/* Price editor: offered only to a user who may change prices */}
                {scope.priceEditable && (
                  <Stack direction="row" spacing={1} sx={{ alignItems: 'center' }}>
                    <TextField
                      size="small"
                      name="product-new-price"
                      label={messages.text('product.newPrice')}
                      inputMode="decimal"
                      onChange={this.emitNewPriceTyped}
                    />
                    <Button
                      variant="outlined"
                      onClick={this.emitChangePrice}
                      sx={{ borderRadius: toPx(StoreTokens.radius.md), textTransform: 'none' }}
                    >
                      {messages.text('product.changePrice')}
                    </Button>
                  </Stack>
                )}

                {/* Quantity selector */}
                <Stack direction="row" spacing={1} sx={{ alignItems: 'center' }}>
                  <Typography variant="body1" sx={{ fontWeight: 'bold' }}>
                    {messages.text('product.quantity')}
                  </Typography>
                  <Paper
                    elevation={0}
                    sx={{
                      borderRadius: toPx(StoreTokens.radius.md),
                      bgcolor: Colors.SurfaceVariant,
                      display: 'flex',
                      alignItems: 'center',
                      px: 0.5,
                    }}
                  >
                    <IconButton size="small" disabled={quantity <= 1} onClick={this.emitDecrement}>
                      <RemoveIcon />
                    </IconButton>
                    <Typography variant="h6" sx={{ fontWeight: 'bold', px: 2.5 }}>
                      {quantity}
                    </Typography>
                    <IconButton size="small" onClick={this.emitIncrement}>
                      <AddIcon />
                    </IconButton>
                  </Paper>
                </Stack>
              </Stack>

              {/* Product image */}
              <Box
                sx={{
                  width: 120,
                  height: 120,
                  borderRadius: toPx(StoreTokens.radius.md),
                  overflow: 'hidden',
                  bgcolor: Colors.SurfaceVariant,
                }}
              >
                <Box
                  component="img"
                  src={EndpointUtils.productImagePath(product.id)}
                  alt={product.name}
                  sx={{ width: 120, height: 120, objectFit: 'contain' }}
                />
              </Box>
            </Stack>

            {/* Action buttons */}
            <Stack direction="row" spacing={2} sx={{ justifyContent: 'center' }}>
              <Button
                variant="outlined"
                onClick={this.emitGoHome}
                sx={{ borderRadius: toPx(StoreTokens.radius.md), height: 48, textTransform: 'none' }}
                startIcon={<ArrowBackIcon />}
              >
                {messages.text('product.back')}
              </Button>
              <Button
                variant="contained"
                onClick={this.emitAddToCart}
                sx={{ borderRadius: toPx(StoreTokens.radius.md), height: 48, textTransform: 'none' }}
                startIcon={<AddShoppingCartIcon />}
              >
                {messages.text('product.addToCart')}
              </Button>
            </Stack>
          </Stack>
        </Box>
      </Box>
    )
  }

  // :: Emissors

  readonly emitDismissError = () => {
    this.scope.errorMessage = undefined
    this.forceUpdate()
  }

  readonly emitAddToCart = () => {
    const { vsid, scope } = this
    bridge.setFormField(vsid, 'p.quantity', scope.quantity)
    bridge.submit(vsid, ON_ADD_TO_CART)
  }

  readonly emitNewPriceTyped = (event: React.ChangeEvent<HTMLInputElement>) => {
    this.newPrice = event.target.value
  }

  readonly emitChangePrice = () => {
    const { vsid } = this
    bridge.setFormField(vsid, 'p.price', this.newPrice)
    bridge.submit(vsid, ON_CHANGE_PRICE)
  }

  readonly emitGoHome = () => {
    const { vsid } = this
    bridge.submit(vsid, ON_OPEN_PRODUCTS)
  }

  readonly emitIncrement = () => {
    const { vsid, scope } = this
    scope.quantity = (scope.quantity ?? 1) + 1
    bridge.setFormField(vsid, 'quantity', scope.quantity)
    this.forceUpdate()
  }

  readonly emitDecrement = () => {
    const { vsid, scope } = this
    const cur = scope.quantity ?? 1
    if (cur > 1) {
      scope.quantity = cur - 1
      bridge.setFormField(vsid, 'quantity', scope.quantity)
      this.forceUpdate()
    }
  }
}

export default BaseViewClass.FC(ProductViewClass, '48b693f67410')

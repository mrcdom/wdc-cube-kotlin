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
import ImageIcon from '@mui/icons-material/Image'
import ArrowBackIcon from '@mui/icons-material/ArrowBack'
import RemoveIcon from '@mui/icons-material/Remove'
import { BaseViewClass } from 'wdc-cube-kotlin-remote-bridge-react'
import { ProductEmitter, type ProductState } from '@root/generated/contract/presenter/restricted/products/ProductScope'
import type { ProductInfo } from '@root/generated/contract/presenter/restricted/products/structs/ProductInfo'
import * as NumberUtils from '@root/utils/NumberUtils'
import * as EndpointUtils from '@root/utils/EndpointUtils'
import { Colors, toPx } from '@root/theme'
import { StoreTokens } from '@root/tokens'
import { messages, translate } from '@root/i18n'

// :: Types

const DefaultProduct: ProductInfo = {
  id: -1,
  name: '',
  description: '',
  price: 0,
}

// :: View

/** The scope as the server sends it, and the quantity the user picks, kept on it by this view. */
type ProductViewState = ProductState & { quantity?: number }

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

export default class ProductView extends BaseViewClass<ProductEmitter, ProductViewState> {
  /** The price being typed: client-side state, sent as `p.price` with "Change price". */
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
    const imagePath = EndpointUtils.productImagePath(product.id)

    return (
      <Box sx={{ display: 'flex', justifyContent: 'center', p: '16px 10px 16px 16px' }}>
        <Box sx={{ maxWidth: 600, width: '100%' }}>
          <Stack direction="column" spacing={2}>
            {/* Error message */}
            {scope.error?.message && (
              <Alert severity="error" sx={{ borderRadius: toPx(StoreTokens.radius.sm) }}>
                {translate(scope.error?.message)}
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
                    {messages.text('cart.quantity')}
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

              {/* Product image, and its replacement: offered only to a user who may replace it */}
              <Stack direction="column" spacing={1} sx={{ alignItems: 'center' }}>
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
                    src={scope.imageVersion ? `${imagePath}?v=${scope.imageVersion}` : imagePath}
                    alt={product.name}
                    sx={{ width: 120, height: 120, objectFit: 'contain' }}
                  />
                </Box>
                {scope.imageProgress ? (
                  <Typography id="product-image-progress" variant="body2" sx={{ color: Colors.OnSurfaceVariant }}>
                    {translate(scope.imageProgress)}
                  </Typography>
                ) : (
                  scope.imageEditable && (
                    <Button component="label" size="small" startIcon={<ImageIcon />} sx={{ textTransform: 'none' }}>
                      {messages.text('product.changeImage')}
                      <input
                        id="product-change-image"
                        type="file"
                        accept="image/png,image/jpeg"
                        hidden
                        onChange={this.emitChangeImage}
                      />
                    </Button>
                  )
                )}
              </Stack>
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
    this.scope.error = undefined
    this.forceUpdate()
  }

  readonly emitAddToCart = () => {
    this.send.onAddToCart(this.scope.quantity ?? 1)
  }

  readonly emitNewPriceTyped = (event: React.ChangeEvent<HTMLInputElement>) => {
    this.newPrice = event.target.value
  }

  readonly emitChangePrice = () => {
    this.send.onChangePrice(this.newPrice)
  }

  readonly emitChangeImage = (event: React.ChangeEvent<HTMLInputElement>) => {
    const file = event.target.files?.[0]
    event.target.value = '' // the same file may be chosen again
    if (file) {
      this.send.onChangeImage(file)
    }
  }

  readonly emitGoHome = () => {
    this.send.onOpenProducts()
  }

  readonly emitIncrement = () => {
    const { scope } = this
    scope.quantity = (scope.quantity ?? 1) + 1
    this.forceUpdate()
  }

  readonly emitDecrement = () => {
    const { scope } = this
    const cur = scope.quantity ?? 1
    if (cur > 1) {
      scope.quantity = cur - 1
      this.forceUpdate()
    }
  }
}

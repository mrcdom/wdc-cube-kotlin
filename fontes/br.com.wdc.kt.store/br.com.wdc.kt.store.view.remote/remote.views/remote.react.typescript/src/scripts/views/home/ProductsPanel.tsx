import React from 'react'
import Box from '@mui/material/Box'
import Card from '@mui/material/Card'
import CardActionArea from '@mui/material/CardActionArea'
import CardContent from '@mui/material/CardContent'
import Chip from '@mui/material/Chip'
import CircularProgress from '@mui/material/CircularProgress'
import Divider from '@mui/material/Divider'
import Stack from '@mui/material/Stack'
import Typography from '@mui/material/Typography'
import { BaseViewClass, BasePanelClass, type ViewProps } from 'wdc-cube-kotlin-remote-bridge-react'
import {
  ProductsPanelEmitter,
  type ProductsPanelState,
} from '@root/generated/contract/presenter/restricted/home/HomeScope'
import type { ProductInfo } from '@root/generated/contract/presenter/restricted/products/structs/ProductInfo'
import * as NumberUtils from '@root/utils/NumberUtils'
import * as EndpointUtils from '@root/utils/EndpointUtils'
import { Colors, toPx } from '@root/theme'
import { StoreTokens } from '@root/tokens'
import { messages } from '@root/i18n'

// :: View

class ProductPanelClass extends BaseViewClass<ViewProps, ProductsPanelState> {
  override render({ className }: ViewProps): React.ReactNode {
    const { vsid, scope } = this
    const products = scope.products

    return (
      <Box className={className} sx={{ p: '12px 6px 12px 12px' }}>
        {/* Section header */}
        <Stack direction="row" sx={{ justifyContent: 'space-between', alignItems: 'center', mb: 1.5 }}>
          <Typography variant="h6" sx={{ fontWeight: 'bold' }}>
            {messages.text('home.products')}
          </Typography>
          {products && (
            <Box
              sx={{ bgcolor: Colors.SecondaryContainer, borderRadius: toPx(StoreTokens.radius.sm), px: 2, py: 0.75 }}
            >
              <Typography variant="caption" sx={{ color: Colors.OnPrimaryContainer }}>
                {messages.text(products.length === 1 ? 'home.itemCountOne' : 'home.itemCountOther', {
                  count: products.length,
                })}
              </Typography>
            </Box>
          )}
        </Stack>

        <Divider sx={{ mb: 1.5 }} />

        {products == null ? (
          /* Loading */
          <Box sx={{ display: 'flex', flexDirection: 'column', alignItems: 'center', justifyContent: 'center', p: 6 }}>
            <CircularProgress />
            <Typography variant="body2" sx={{ mt: 1.5, color: Colors.OnSurfaceVariant }}>
              {messages.text('home.loadingProducts')}
            </Typography>
          </Box>
        ) : products.length === 0 ? (
          <Box sx={{ display: 'flex', justifyContent: 'center', p: 6 }}>
            <Typography variant="body1" sx={{ color: Colors.OnSurfaceVariant }}>
              {messages.text('home.noProducts')}
            </Typography>
          </Box>
        ) : (
          /* Product grid */
          <Box
            sx={{
              display: 'grid',
              gridTemplateColumns: 'repeat(auto-fill, minmax(160px, 1fr))',
              gap: 1.5,
            }}
          >
            {products.map((product) => (
              <CardProduto key={product.id} vsid={vsid} product={product} />
            ))}
          </Box>
        )}
      </Box>
    )
  }
}
export default BaseViewClass.FC(ProductPanelClass, ProductsPanelEmitter.CLASS_ID)

// :: Internal - CardProduto

type CardProdutoProps = {
  vsid: string
  product: ProductInfo
}

class CardProdutoClass extends BasePanelClass<CardProdutoProps> {
  vsid!: string
  product!: ProductInfo
  /** The events of the panel's scope: each card sends them on the panel's view. */
  readonly send = new ProductsPanelEmitter(this)

  override render({ vsid, product }: CardProdutoProps): React.ReactNode {
    this.vsid = vsid
    this.product = product

    return (
      <Card
        elevation={0}
        sx={{
          borderRadius: toPx(StoreTokens.radius.sm),
          '&:hover': { boxShadow: '0 2px 8px rgba(0,0,0,0.12)' },
        }}
      >
        <CardActionArea onClick={this.emitOpenProduct}>
          {/* Product image */}
          <Box
            component="img"
            src={EndpointUtils.productImagePath(product.id)}
            alt={product.name}
            sx={{
              width: '100%',
              height: 140,
              objectFit: 'contain',
              bgcolor: Colors.SurfaceVariant,
            }}
          />
          <CardContent>
            <Typography variant="subtitle1" sx={{ fontWeight: 'bold' }}>
              {product.name}
            </Typography>
            <Chip
              label={`$${NumberUtils.format(product.price)}`}
              size="small"
              sx={{
                mt: 1.5,
                bgcolor: Colors.PriceBackground,
                color: Colors.PriceColor,
                fontWeight: 'bold',
                borderRadius: toPx(StoreTokens.radius.sm),
              }}
            />
          </CardContent>
        </CardActionArea>
      </Card>
    )
  }

  // :: Emissors

  emitOpenProduct = () => {
    this.send.onOpenProduct(this.product.id)
  }
}

const CardProduto = BasePanelClass.FC(CardProdutoClass)

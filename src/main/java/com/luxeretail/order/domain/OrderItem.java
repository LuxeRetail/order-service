package com.luxeretail.order.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.util.UUID;

@Entity
@Table(name = "order_items")
public class OrderItem {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "order_item_id", updatable = false, nullable = false)
    private UUID orderItemId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    private Order order;

    @Column(name = "line_no", nullable = false)
    private int lineNo;

    @Column(name = "sku", nullable = false, length = 64)
    private String sku;

    @Column(name = "product_id", length = 64)
    private String productId;

    /** Snapshot of the product name at purchase time. */
    @Column(name = "product_name", nullable = false, length = 255)
    private String productName;

    @Column(name = "variant_label", length = 128)
    private String variantLabel;

    /** Snapshot of the unit price at purchase time (minor units, e.g. cents). */
    @Column(name = "unit_price_minor", nullable = false)
    private long unitPriceMinor;

    @Column(name = "quantity", nullable = false)
    private int quantity;

    /** Discount applied to this line at purchase time (minor units). */
    @Column(name = "line_discount_minor", nullable = false)
    private long lineDiscountMinor;

    @Column(name = "line_total_minor", nullable = false)
    private long lineTotalMinor;

    public UUID getOrderItemId() {
        return orderItemId;
    }

    public Order getOrder() {
        return order;
    }

    public void setOrder(Order order) {
        this.order = order;
    }

    public int getLineNo() {
        return lineNo;
    }

    public void setLineNo(int lineNo) {
        this.lineNo = lineNo;
    }

    public String getSku() {
        return sku;
    }

    public void setSku(String sku) {
        this.sku = sku;
    }

    public String getProductId() {
        return productId;
    }

    public void setProductId(String productId) {
        this.productId = productId;
    }

    public String getProductName() {
        return productName;
    }

    public void setProductName(String productName) {
        this.productName = productName;
    }

    public String getVariantLabel() {
        return variantLabel;
    }

    public void setVariantLabel(String variantLabel) {
        this.variantLabel = variantLabel;
    }

    public long getUnitPriceMinor() {
        return unitPriceMinor;
    }

    public void setUnitPriceMinor(long unitPriceMinor) {
        this.unitPriceMinor = unitPriceMinor;
    }

    public int getQuantity() {
        return quantity;
    }

    public void setQuantity(int quantity) {
        this.quantity = quantity;
    }

    public long getLineDiscountMinor() {
        return lineDiscountMinor;
    }

    public void setLineDiscountMinor(long lineDiscountMinor) {
        this.lineDiscountMinor = lineDiscountMinor;
    }

    public long getLineTotalMinor() {
        return lineTotalMinor;
    }

    public void setLineTotalMinor(long lineTotalMinor) {
        this.lineTotalMinor = lineTotalMinor;
    }
}

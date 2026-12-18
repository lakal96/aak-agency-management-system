package lk.aak.agency.stocksnap;

import jakarta.persistence.*;

import java.math.BigDecimal;

@Entity
@Table(name = "stock_snapshot_line")
public class StockSnapshotLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "snapshot_id", nullable = false)
    private StockSnapshot snapshot;

    @Column(name = "product_name", nullable = false, length = 200)
    private String productName;

    @Column(nullable = false)
    private long packs;

    @Column(name = "selling_price", precision = 12, scale = 2)
    private BigDecimal sellingPrice;

    @Column(name = "cost_price", precision = 12, scale = 2)
    private BigDecimal costPrice;

    protected StockSnapshotLine() { }

    StockSnapshotLine(StockSnapshot snapshot, String productName, long packs, BigDecimal sellingPrice, BigDecimal costPrice) {
        this.snapshot = snapshot;
        this.productName = productName;
        this.packs = packs;
        this.sellingPrice = sellingPrice;
        this.costPrice = costPrice;
    }

    public String getProductName() { return productName; }
    public long getPacks() { return packs; }
    public BigDecimal getSellingPrice() { return sellingPrice; }
    public BigDecimal getCostPrice() { return costPrice; }
}

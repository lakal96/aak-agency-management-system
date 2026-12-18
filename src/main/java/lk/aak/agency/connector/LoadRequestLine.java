package lk.aak.agency.connector;

import jakarta.persistence.*;

/** One product on a load request: what the rep asked for, what he counted on the lorry (may be unknown), and what the checker approves. */
@Entity
@Table(name = "load_request_line")
public class LoadRequestLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "load_request_id", nullable = false)
    private LoadRequest request;

    @Column(name = "line_no", nullable = false)
    private int lineNo;

    @Column(name = "product_name", nullable = false, length = 200)
    private String productName;

    @Column(nullable = false)
    private int asked;

    @Column(name = "on_lorry")
    private Integer onLorry;

    @Column(nullable = false)
    private int approved;

    /** selling price of one pack, when known (from Connect Plus). Only used to show the value of the load. */
    @Column(precision = 12, scale = 2)
    private java.math.BigDecimal price;

    protected LoadRequestLine() { }

    LoadRequestLine(LoadRequest request, int lineNo, String productName, int asked, Integer onLorry) {
        this.request = request;
        this.lineNo = lineNo;
        this.productName = productName;
        this.asked = asked;
        this.onLorry = onLorry;
        this.approved = asked;
    }

    public Long getId() { return id; }
    public int getLineNo() { return lineNo; }
    public String getProductName() { return productName; }
    public int getAsked() { return asked; }
    public Integer getOnLorry() { return onLorry; }
    public int getApproved() { return approved; }
    void setApproved(int approved) { this.approved = approved; }
    public java.math.BigDecimal getPrice() { return price; }
    void setPrice(java.math.BigDecimal price) { this.price = price; }
}

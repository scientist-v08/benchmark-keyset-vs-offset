package bench;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "items")
public class Item {

    @Id
    private Long id;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    private int category;

    private String title;

    private String payload;

    @Column(name = "amount_cents")
    private long amountCents;

    public Long getId() { return id; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public int getCategory() { return category; }
    public String getTitle() { return title; }
    public String getPayload() { return payload; }
    public long getAmountCents() { return amountCents; }
}

package com.eypasoft.euframe.message.chat.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import lombok.Getter;
import lombok.Setter;
import java.time.Instant;

@Getter
@Setter
@Entity
@Table(schema = "message", name = "chat_message")
public class ChatMessage {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long senderId;
    private Long receiverId;

    @Column(columnDefinition = "TEXT")
    private String content;

    private Integer type;
    private Integer status;

    private Instant createdAt;

    /**
     * 仅用于前端乐观 UI 的临时回声 id：客户端发送时生成（如 "tmp-xxx"），
     * 服务端在推送给"原发送方"那条 echo 时原样回传，前端用它把"pending"占位
     * 替换成入库后的真实记录。
     *
     * @Transient 保证不入 DB；Jackson 仍会序列化 / 反序列化，达成端到端透传。
     */
    @Transient
    private String clientId;

    @PrePersist
    public void prePersist() {
        this.createdAt = Instant.now();
        if (this.status == null) this.status = 0;
    }
}

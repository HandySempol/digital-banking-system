package com.digitalbanking.digital_banking_system.sharding;

import com.digitalbanking.digital_banking_system.entity.Account;
import com.digitalbanking.digital_banking_system.entity.User;
import com.digitalbanking.digital_banking_system.enums.AccountStatus;
import com.digitalbanking.digital_banking_system.enums.AccountType;
import com.digitalbanking.digital_banking_system.enums.Role;
import com.digitalbanking.digital_banking_system.enums.Status;
import com.digitalbanking.digital_banking_system.util.AccountNumberGenerator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.math.BigDecimal;
import java.util.List;
import java.util.OptionalInt;

import static org.assertj.core.api.Assertions.assertThat;

class ShardingAndSessionUnitTest {

    @AfterEach
    void tearDown() {
        ShardContextHolder.clear();
    }

    @Test
    @DisplayName("Should map user_id mod 5 to shards 0..4 matching PDF architecture")
    void shardForUserId_Mod5Mapping() {
        assertThat(ShardResolver.shardForUserId(5L)).isEqualTo(0);
        assertThat(ShardResolver.shardName(0)).isEqualTo("shard-1");

        assertThat(ShardResolver.shardForUserId(1L)).isEqualTo(1);
        assertThat(ShardResolver.shardName(1)).isEqualTo("shard-2");

        assertThat(ShardResolver.shardForUserId(7L)).isEqualTo(2);
        assertThat(ShardResolver.shardName(2)).isEqualTo("shard-3");

        assertThat(ShardResolver.shardForUserId(8L)).isEqualTo(3);
        assertThat(ShardResolver.shardName(3)).isEqualTo("shard-4");

        assertThat(ShardResolver.shardForUserId(9L)).isEqualTo(4);
        assertThat(ShardResolver.shardName(4)).isEqualTo("shard-5");
    }

    @Test
    @DisplayName("Should prepend ProxySQL read/write and shard SQL hint comments")
    void statementInspector_PrependsProxySqlHints() {
        ProxySqlShardStatementInspector inspector = new ProxySqlShardStatementInspector();
        ShardContextHolder.setCurrentUserId(7L); // 7 mod 5 = 2 (Shard 3)

        String readSql = inspector.inspect("select u.id, u.email from users u where u.id = ?");
        assertThat(readSql).startsWith("/* shard=2,rw=r,uid=7 */ ");

        String lockingSelectSql = inspector.inspect("select a.id from accounts a where a.account_number = ? for update");
        assertThat(lockingSelectSql).startsWith("/* shard=2,rw=w,uid=7 */ ");

        String writeSql = inspector.inspect("insert into transactions (amount) values (?)");
        assertThat(writeSql).startsWith("/* shard=2,rw=w,uid=7 */ ");
    }

    @Test
    @DisplayName("Should encode and extract user_id mod 5 shard digit in account numbers")
    void accountNumberGenerator_EncodesAndExtractsShard() {
        AccountNumberGenerator generator = new AccountNumberGenerator();

        for (long userId = 1; userId <= 10; userId++) {
            String accNum = generator.generateForUser(userId, 5);
            assertThat(accNum).hasSize(16).startsWith("1001");
            OptionalInt extracted = AccountNumberGenerator.extractShard(accNum, 5);
            assertThat(extracted).isPresent();
            assertThat(extracted.getAsInt()).isEqualTo((int) (userId % 5));
        }
    }

    @Test
    @DisplayName("Should serialize User safely for Redis Session without failing on Account collections")
    void user_SerializesCleanlyForRedisSession() throws Exception {
        User user = User.builder()
                .id(12L)
                .email("nasabah@bank.id")
                .password("hashed")
                .firstName("Budi")
                .lastName("Santoso")
                .role(Role.CUSTOMER)
                .status(Status.ACTIVE)
                .build();

        // Attach a non-Serializable Account entity to simulate loaded/proxied JPA state
        Account nonSerializableAccount = Account.builder()
                .id(1L)
                .accountNumber("1001200000000001")
                .accountType(AccountType.SAVINGS)
                .user(user)
                .balance(BigDecimal.TEN)
                .status(AccountStatus.ACTIVE)
                .build();
        user.setAccounts(List.of(nonSerializableAccount));

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ObjectOutputStream oos = new ObjectOutputStream(baos)) {
            oos.writeObject(user);
        }

        User deserialized;
        try (ObjectInputStream ois = new ObjectInputStream(new ByteArrayInputStream(baos.toByteArray()))) {
            deserialized = (User) ois.readObject();
        }

        assertThat(deserialized.getId()).isEqualTo(12L);
        assertThat(deserialized.getEmail()).isEqualTo("nasabah@bank.id");
        assertThat(deserialized.getAccounts()).isEmpty();
    }
}

CREATE TABLE accounts (
                          id UUID PRIMARY KEY,
                          account_number VARCHAR(32) NOT NULL UNIQUE,
                          owner_name VARCHAR(120) NOT NULL,
                          currency CHAR(3) NOT NULL DEFAULT 'INR',
                          balance NUMERIC(19, 4) NOT NULL CHECK (balance >= 0),
                          status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
                          created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
                          updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

CREATE TABLE transactions (
                              id UUID PRIMARY KEY,
                              idempotency_key VARCHAR(128) NOT NULL UNIQUE,
                              source_account_id UUID NOT NULL REFERENCES accounts(id),
                              destination_account_number VARCHAR(32) NOT NULL,
                              amount NUMERIC(19, 4) NOT NULL CHECK (amount > 0),
                              currency CHAR(3) NOT NULL DEFAULT 'INR',
                              status VARCHAR(24) NOT NULL,
                              partner_reference_id VARCHAR(128),
                              failure_reason TEXT,
                              created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
                              updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

CREATE TABLE ledger_entries (
                                id UUID PRIMARY KEY,
                                transaction_id UUID NOT NULL REFERENCES transactions(id),
                                account_id UUID NOT NULL REFERENCES accounts(id),
                                entry_type VARCHAR(10) NOT NULL CHECK (entry_type IN ('DEBIT', 'CREDIT')),
                                amount NUMERIC(19, 4) NOT NULL CHECK (amount > 0),
                                balance_after NUMERIC(19, 4) NOT NULL,
                                created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

CREATE TABLE idempotency_records (
                                     idempotency_key VARCHAR(128) PRIMARY KEY,
                                     request_hash VARCHAR(64) NOT NULL,
                                     status VARCHAR(20) NOT NULL,
                                     response_payload TEXT,
                                     http_status INT,
                                     created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
                                     expires_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_transactions_source_account ON transactions(source_account_id);
CREATE INDEX idx_transactions_status ON transactions(status);
CREATE INDEX idx_ledger_entries_account_id ON ledger_entries(account_id);
# Digital Banking System

A comprehensive digital banking platform built with Spring Boot 3.4.1, featuring account management, fund transfers, JWT authentication, and a Thymeleaf-based web interface.

## Features

- **User Management**: Registration, login, profile management
- **Account Management**: Create savings/current accounts, view balances, account statements
- **Transactions**: Deposits, withdrawals, fund transfers
- **Security**: JWT-based authentication for API, form-based authentication for web UI
- **Admin Panel**: User management, account freezing/unfreezing, audit logs
- **Web Interface**: Responsive Bootstrap-based UI with Thymeleaf templates

## Tech Stack

- **Backend**: Spring Boot 3.4.1, Spring Security, Spring Data JPA
- **Frontend**: Thymeleaf, Bootstrap 5, Bootstrap Icons
- **Database**: H2 (development), Oracle (production-ready)
- **Authentication**: JWT (JSON Web Tokens)
- **Build Tool**: Maven

## Prerequisites

- Java 17 or higher
- Maven 3.6+
- (Optional) Docker for containerized deployment

## Quick Start

### Running Locally

1. Clone the repository:
```bash
git clone <repository-url>
cd digital-banking-system
```

2. Run the application:
```bash
mvn spring-boot:run
```

3. Access the application:
   - Web UI: http://localhost:8080
   - H2 Console: http://localhost:8080/h2-console
   - API Base URL: http://localhost:8080/api/v1

### Using Docker

```bash
docker-compose up --build
```

## API Endpoints

### Authentication
- `POST /api/v1/auth/register` - Register new user
- `POST /api/v1/auth/login` - Login
- `POST /api/v1/auth/refresh` - Refresh token

### Users
- `GET /api/v1/users/me` - Get current user
- `PUT /api/v1/users/me` - Update profile
- `POST /api/v1/users/me/change-password` - Change password

### Accounts
- `POST /api/v1/accounts` - Create account
- `GET /api/v1/accounts` - Get user's accounts
- `GET /api/v1/accounts/{accountNumber}` - Get account details
- `GET /api/v1/accounts/{accountNumber}/balance` - Get balance
- `GET /api/v1/accounts/{accountNumber}/statement` - Get statement

### Transactions
- `POST /api/v1/transactions/deposit` - Deposit
- `POST /api/v1/transactions/withdraw` - Withdraw
- `POST /api/v1/transactions/transfer` - Transfer
- `GET /api/v1/transactions` - Get transaction history

### Admin (requires ADMIN role)
- `GET /api/v1/admin/users` - Get all users
- `POST /api/v1/admin/users/{id}/deactivate` - Deactivate user
- `POST /api/v1/admin/accounts/{accountNumber}/freeze` - Freeze account

## Project Structure

```
src/main/java/com/digitalbanking/digital_banking_system/
├── config/          # Configuration classes
├── controller/      # REST API controllers
│   └── web/         # Thymeleaf web controllers
├── dto/             # Data Transfer Objects
│   ├── request/     # Request DTOs
│   └── response/    # Response DTOs
├── entity/          # JPA entities
├── enums/           # Enumerations
├── exception/       # Custom exceptions
├── mapper/          # Entity-DTO mappers
├── repository/      # JPA repositories
├── security/        # Security components
├── service/         # Service interfaces
│   └── impl/        # Service implementations
└── util/            # Utility classes
```

## Configuration

Key configuration in `application.properties`:

```properties
# Server
server.port=8080

# Database (H2 for development)
spring.datasource.url=jdbc:h2:mem:digitalbank

# JWT
app.jwt.secret=${JWT_SECRET:your-secret-key}
app.jwt.expiration=86400000
```

## Testing

Run tests:
```bash
mvn test
```

## License

This project is for educational purposes.

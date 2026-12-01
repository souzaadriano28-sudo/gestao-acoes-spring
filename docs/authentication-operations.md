# Autenticação e administração de contas

O Atlas Carteira usa contas persistidas e JWT Bearer. A sessão no servidor com cookie `ATLAS_SESSION` HttpOnly permanece temporariamente para o frontend atual. O cadastro público atribui `USER` e cria a carteira `Principal`.

## Versões e hash efetivos

O BOM do Spring Boot governa as versões do Spring Security. O `DelegatingPasswordEncoder` persiste o identificador do algoritmo junto ao hash. Novas senhas usam `{bcrypt}` com custo padrão 10. O formato delegável permite elevar o custo ou migrar o algoritmo posteriormente.

## Primeiro bootstrap

Em um banco vazio, forneça `ADMIN_INITIAL_USERNAME` e `ADMIN_INITIAL_PASSWORD` pelo cofre ou pelas variáveis do runtime. A senha inicial deve ter de 12 a 128 caracteres e diferir do usuário. Em um banco existente, `ADMIN_INITIAL_USERNAME` deve indicar a conta habilitada que receberá `ADMIN` na primeira inicialização após a migração. O bootstrap conserva o ID, o hash e a carteira dessa conta. As demais contas existentes recebem `USER`. Depois da atribuição inicial, reiniciar não reaplica o papel.

A conta inicial tem somente `ADMIN`. Se ela também precisar acessar a própria carteira, atribua `USER` pela API administrativa. Preserve em sigilo os valores de `.env`, cookies, tokens, dumps de contas e logs de tráfego de `/auth`.

## Sessão, HTTPS e limites

- timeout ocioso padrão: 30 minutos;
- cookie: `HttpOnly`, `SameSite=Lax`, `Path=/`; `Secure=true` é obrigatório sob HTTPS;
- o Compose local publica somente HTTP em loopback e declara `SESSION_COOKIE_SECURE=false` como exceção explícita;
- cinco falhas em quinze minutos bloqueiam conta e origem por quinze minutos;
- o bloqueio de conta persiste no PostgreSQL; o de origem é local à única réplica;
- antes de escalar horizontalmente, mova sessões e bloqueios de origem para armazenamento compartilhado.

## Contratos

`GET /auth/csrf` prepara o token para `POST /auth/login` e `POST /auth/register`. Ambos preservam `authenticated` e `username`. O login também devolve `accessToken` e `tokenType` (`Bearer`). `GET /auth/session` aceita sessão ou Bearer. A API de negócio aceita `Authorization: Bearer <token>` sem CSRF. Requisições autenticadas por cookie continuam exigindo CSRF em escritas. O cliente envia Bearer exclusivamente para a API e obtém um novo token pelo login quando precisar.

Configure `AUTH_JWT_SECRET_BASE64` no cofre com Base64 de pelo menos 32 bytes aleatórios. `AUTH_JWT_ISSUER` identifica a emissão e `AUTH_JWT_LIFETIME` controla a validade. Use chaves distintas por ambiente. A troca da chave invalida tokens assinados com a anterior. Ao implantar esta versão, clientes com sessões antigas devem entrar novamente para receber a identidade por ID.

`POST /auth/logout` encerra a sessão por cookie e exige CSRF. O JWT de acesso segue válido até expirar, salvo desativação da conta ou rotação da chave. A API consulta os papéis atuais a cada requisição. Desativar uma conta invalida tokens e sessões já emitidos mesmo após a reativação. A reativação exige um novo login. Os health checks agregados continuam públicos com detalhes ocultos.

### Administração

| Método e rota | Operação |
|---|---|
| `GET /admin/usuarios` | Lista contas |
| `GET /admin/usuarios/{id}` | Consulta uma conta |
| `PATCH /admin/usuarios/{id}/status` | Atualiza `enabled` |
| `PUT /admin/usuarios/{id}/papeis` | Substitui o conjunto `roles` por `USER`, `ADMIN`, ambos ou um conjunto vazio |

Essas rotas exigem `ADMIN`. As respostas incluem `id`, `username`, `enabled` e `roles`. Remover o papel ou desativar o último administrador ativo retorna `409` com `LAST_ACTIVE_ADMIN`. A carteira e os cadastros de negócio continuam exigindo `USER` e respeitando o proprietário.

Produção deve usar HTTPS e `SESSION_COOKIE_SECURE=true`. O proxy confiável deve sobrescrever `X-Forwarded-For`; nunca habilite `AUTH_TRUST_FORWARDED_HEADERS` quando o backend puder ser acessado diretamente por clientes não confiáveis.

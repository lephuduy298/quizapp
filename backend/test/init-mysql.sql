-- Local test user may create/drop only generated test databases, never production.
GRANT ALL PRIVILEGES ON `quizai_auth_test_%`.* TO 'quizai_test'@'%';

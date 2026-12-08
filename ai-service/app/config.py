from pydantic_settings import BaseSettings

class Settings(BaseSettings):
    embedding_model: str = "sentence-transformers/all-MiniLM-L6-v2"
    embedding_dimension: int = 384
    port: int = 8000

    class Config:
        env_file = ".env"

settings = Settings()

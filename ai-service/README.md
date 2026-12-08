# EduGraph AI Embedding Service

This is an independent Python FastAPI service for EduGraph that converts text into 384-dimensional vector embeddings using the `sentence-transformers/all-MiniLM-L6-v2` model.

## Prerequisites
- Python 3.9+
- Virtual Environment (`venv`)

## Installation & Setup

1. **Navigate to the ai-service directory:**
   ```bash
   cd ai-service
   ```

2. **Create and activate a virtual environment:**
   ```bash
   python -m venv venv
   # On Windows:
   .\venv\Scripts\activate
   # On macOS/Linux:
   source venv/bin/activate
   ```

3. **Install dependencies:**
   ```bash
   pip install -r requirements.txt
   ```

4. **Environment Variables:**
   Copy `.env.example` to `.env` if you wish to override default configurations.
   ```bash
   cp .env.example .env
   ```

## Starting the Server

Run the server with Uvicorn:
```bash
uvicorn app.main:app --host 0.0.0.0 --port 8000
```
*(The model will be downloaded automatically the first time you run this, which may take a minute.)*

## API Endpoints

### 1. Health Check
`GET /health`
Returns the status of the API and verifies that the model is loaded in memory.
**Response:**
```json
{
  "status": "UP",
  "model": "sentence-transformers/all-MiniLM-L6-v2",
  "dimension": 384
}
```

### 2. Single Text Embedding
`POST /api/embeddings/generate`
**Request:**
```json
{
  "text": "A semaphore is a synchronization primitive used to control access to shared resources."
}
```
**Response:**
```json
{
  "embedding": [0.015, -0.022, ...],
  "dimension": 384,
  "model": "sentence-transformers/all-MiniLM-L6-v2"
}
```

### 3. Batch Text Embedding
`POST /api/embeddings/generate-batch`
**Request:**
```json
{
  "texts": [
    "A process is a program in execution.",
    "A thread is the smallest unit of CPU execution."
  ]
}
```
**Response:**
```json
{
  "embeddings": [
    [0.015, -0.022, ...],
    [-0.041, 0.088, ...]
  ],
  "dimension": 384,
  "model": "sentence-transformers/all-MiniLM-L6-v2"
}
```

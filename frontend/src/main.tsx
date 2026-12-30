import React from 'react'
import ReactDOM from 'react-dom/client'
import App from './App'
import { installAuthToken } from './auth'
import '@fontsource-variable/inter'
import '@fontsource-variable/jetbrains-mono'
import './style.css'

installAuthToken()

ReactDOM.createRoot(document.getElementById('app')!).render(
  <React.StrictMode>
    <App />
  </React.StrictMode>
)

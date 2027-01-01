import React from 'react'
import ReactDOM from 'react-dom/client'
import App from './App'
import { installLocalIdentity } from './auth'
import '@fontsource-variable/inter'
import '@fontsource-variable/jetbrains-mono'
import './style.css'

installLocalIdentity()

ReactDOM.createRoot(document.getElementById('app')!).render(
  <React.StrictMode>
    <App />
  </React.StrictMode>
)

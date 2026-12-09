import React, { useState, useEffect, useRef } from 'react';
import { Link } from 'react-router-dom';
import axios from 'axios';
import { Search, Plus, Filter, Edit, Trash, FileText, Video, Book, FileCode, Library, ChevronRight, X, UploadCloud, Folder, Globe } from 'lucide-react';

export default function ResourceManagement() {
  const [resources, setResources] = useState<any[]>([]);
  const [loading, setLoading] = useState(true);
  const [showUploadModal, setShowUploadModal] = useState(false);
  const [uploadMode, setUploadMode] = useState<'file' | 'url'>('file');
  const [uploading, setUploading] = useState(false);
  const [searchQuery, setSearchQuery] = useState('');
  const [selectedTopic, setSelectedTopic] = useState('ALL');
  const fileInputRef = useRef<HTMLInputElement>(null);

  const [uploadForm, setUploadForm] = useState({
    url: '',
    title: '',
    description: '',
    difficulty: 'Intermediate',
    topic: 'AUTO'
  });

  useEffect(() => {
    fetchResources();
  }, []);

  
  const handleDelete = async (id: string) => {
    if (!window.confirm('Are you sure you want to delete this resource and all its sections and chunks?')) return;
    try {
      await axios.delete(`/api/resources/${id}`);
      setResources(resources.filter(r => r.id !== id));
    } catch (e) {
      alert('Failed to delete resource');
    }
  };

  const fetchResources = async () => {
    try {
      const res = await axios.get('/api/resources');
      setResources(res.data);
    } catch (err) {
      console.error(err);
    } finally {
      setLoading(false);
    }
  };

  const handleUploadSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (uploadMode === 'file' && !fileInputRef.current?.files?.[0]) {
        alert("Please select a file to upload.");
        return;
    }
    if (uploadMode === 'url' && !uploadForm.url.trim()) {
        alert("Please enter a website URL.");
        return;
    }

    setUploading(true);
    try {
        if (uploadMode === 'url') {
            await axios.post('/api/resources/import-url', {
                url: uploadForm.url,
                title: uploadForm.title,
                description: uploadForm.description,
                difficulty: uploadForm.difficulty,
                topic: uploadForm.topic
            });
        } else {
            const file = fileInputRef.current!.files![0];
            const formData = new FormData();
            formData.append('file', file);
            formData.append('title', uploadForm.title);
            formData.append('description', uploadForm.description);
            formData.append('difficulty', uploadForm.difficulty);
            formData.append('topic', uploadForm.topic);
            await axios.post('/api/resources/upload', formData, {
                headers: { 'Content-Type': 'multipart/form-data' }
            });
        }
        setShowUploadModal(false);
        setUploadForm({ url: '', title: '', description: '', difficulty: 'Intermediate', topic: 'AUTO' });
        fetchResources(); // Refresh list
    } catch (err) {
        console.error(err);
        alert(uploadMode === 'url' ? "Failed to import website URL." : "Failed to upload file.");
    } finally {
        setUploading(false);
    }
  };

  const getIcon = (type: string) => {
    switch (type) {
      case 'VIDEO':
      case 'NPTEL_LECTURE': return <Video className="w-5 h-5 text-rose-400" />;
      case 'PDF':
      case 'DOCX':
      case 'PPTX':
      case 'TEXT':
      case 'MARKDOWN':
      case 'DOCUMENTATION': return <FileText className="w-5 h-5 text-sky-400" />;
      case 'BOOK': return <Book className="w-5 h-5 text-amber-400" />;
      case 'GITHUB':
      case 'CODING_PROBLEM': return <FileCode className="w-5 h-5 text-emerald-400" />;
      default: return <Library className="w-5 h-5 text-indigo-400" />;
    }
  };

  return (
    <div className="p-8 h-full overflow-y-auto bg-slate-950">
      <div className="max-w-7xl mx-auto">
        <div className="flex flex-col md:flex-row justify-between items-start md:items-center mb-10 gap-4">
          <div>
            <h1 className="text-3xl font-bold tracking-tight text-white mb-1">Resource Library</h1>
            <p className="text-slate-400 text-sm">Manage learning materials, PDFs, and external links mapping to the Knowledge Graph.</p>
          </div>
          <button 
            onClick={() => setShowUploadModal(true)}
            className="flex items-center gap-2 bg-gradient-to-r from-indigo-500 to-purple-600 hover:from-indigo-400 hover:to-purple-500 text-white px-5 py-2.5 rounded-xl font-semibold shadow-lg shadow-indigo-500/25 transition-all transform hover:scale-105"
          >
            <Plus className="w-4 h-4" /> Upload Material
          </button>
        </div>

        <div className="flex flex-col sm:flex-row gap-4 mb-5">
          <div className="flex-1 relative group">
            <Search className="w-5 h-5 absolute left-4 top-3 text-slate-500 group-focus-within:text-indigo-400 transition-colors" />
            <input 
              type="text" 
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              placeholder="Search resources by title, topic, or description..." 
              className="w-full bg-slate-900/50 border border-slate-800 rounded-xl py-3 pl-12 pr-4 focus:outline-none focus:ring-2 focus:ring-indigo-500/50 focus:border-indigo-500 transition-all text-slate-200 placeholder-slate-500 shadow-inner" 
            />
          </div>
          <button onClick={() => setSelectedTopic('ALL')} className="flex items-center gap-2 bg-slate-900 border border-slate-800 hover:bg-slate-800 hover:border-slate-700 text-slate-300 px-5 py-3 rounded-xl font-medium transition-all">
            <Filter className="w-4 h-4" /> {selectedTopic === 'ALL' ? 'All Topics' : selectedTopic}
          </button>
        </div>

        {/* Topic Folder Pills */}
        {(() => {
          const topics = Array.from(new Set(resources.map(r => r.topic || 'General'))).sort();
          if (topics.length === 0) return null;
          return (
            <div className="flex flex-wrap items-center gap-2 mb-8">
              <button
                onClick={() => setSelectedTopic('ALL')}
                className={`px-3.5 py-1.5 rounded-lg text-xs font-semibold transition-all border ${selectedTopic === 'ALL' ? 'bg-indigo-600 text-white border-indigo-500' : 'bg-slate-900/60 text-slate-400 border-slate-800 hover:text-white'}`}
              >
                All ({resources.length})
              </button>
              {topics.map(t => (
                <button
                  key={t}
                  onClick={() => setSelectedTopic(t)}
                  className={`flex items-center gap-1.5 px-3.5 py-1.5 rounded-lg text-xs font-semibold transition-all border ${selectedTopic === t ? 'bg-indigo-600 text-white border-indigo-500' : 'bg-slate-900/60 text-slate-400 border-slate-800 hover:text-white'}`}
                >
                  <Folder className="w-3.5 h-3.5" />
                  {t} ({resources.filter(r => (r.topic || 'General') === t).length})
                </button>
              ))}
            </div>
          );
        })()}

        {loading ? (
          <div className="flex justify-center items-center py-20">
            <div className="animate-spin rounded-full h-10 w-10 border-b-2 border-indigo-500"></div>
          </div>
        ) : (
          <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4 gap-6">
            {resources
              .filter(r => selectedTopic === 'ALL' || (r.topic || 'General') === selectedTopic)
              .filter(r => {
                const q = searchQuery.trim().toLowerCase();
                if (!q) return true;
                return (
                  (r.title || '').toLowerCase().includes(q) ||
                  (r.topic || '').toLowerCase().includes(q) ||
                  (r.description || '').toLowerCase().includes(q)
                );
              })
              .map((r) => (
              <div key={r.id} className="group relative bg-slate-900/50 backdrop-blur-sm border border-slate-800 rounded-2xl p-6 flex flex-col hover:bg-slate-800/80 hover:border-slate-700 transition-all duration-300 hover:shadow-xl hover:shadow-indigo-500/5">
                <div className="absolute top-4 right-4 flex gap-1 opacity-0 group-hover:opacity-100 transition-opacity">
                  <button className="p-1.5 bg-slate-800 rounded-md text-slate-400 hover:text-white hover:bg-slate-700 transition-colors"><Edit className="w-3.5 h-3.5" /></button>
                  <button onClick={(e) => { e.preventDefault(); handleDelete(r.id); }} className="p-1.5 bg-slate-800 rounded-md text-slate-400 hover:text-rose-400 hover:bg-slate-700 transition-colors"><Trash className="w-3.5 h-3.5" /></button>
                </div>
                
                <div className="flex items-center gap-2 flex-wrap mb-4">
                  <div className="p-2.5 bg-slate-950 rounded-xl border border-slate-800 shadow-inner">
                    {getIcon(r.resourceType)}
                  </div>
                  <span className="text-xs font-bold uppercase tracking-wider text-slate-500 bg-slate-950 px-2 py-1 rounded-md border border-slate-800/60">
                    {r.resourceType}
                  </span>
                  <span className="flex items-center gap-1 text-xs font-semibold text-indigo-400 bg-indigo-500/10 px-2 py-1 rounded-md border border-indigo-500/20">
                    <Folder className="w-3 h-3" /> {r.topic || 'General'}
                  </span>
                </div>

                <Link to={/resources/ + r.id} className="text-lg font-bold text-slate-100 mb-2 leading-tight group-hover:text-indigo-400 transition-colors line-clamp-2">
                  {r.title}
                </Link>
                
                <p className="text-sm text-slate-400 line-clamp-3 mb-5 flex-1 leading-relaxed">
                  {r.description}
                </p>

                <div className="flex flex-col gap-3 mt-auto pt-4 border-t border-slate-800/60">
                  <div className="flex items-center justify-between text-xs font-medium">
                    <span className="text-slate-500">{r.difficulty}</span>
                    <span className="text-slate-500">{r.source}</span>
                  </div>
                  <Link to={/resources/ + r.id} className="flex items-center justify-between bg-indigo-500/10 text-indigo-400 px-4 py-2 rounded-lg text-sm font-semibold group-hover:bg-indigo-500 group-hover:text-white transition-all">
                    View Structure
                    <ChevronRight className="w-4 h-4" />
                  </Link>
                </div>
              </div>
            ))}
          </div>
        )}
      </div>

      {showUploadModal && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-950/80 backdrop-blur-sm p-4">
          <div className="bg-slate-900 border border-slate-800 rounded-2xl p-6 w-full max-w-lg shadow-2xl relative">
            <button 
                onClick={() => setShowUploadModal(false)}
                className="absolute top-4 right-4 text-slate-400 hover:text-white"
            >
                <X className="w-5 h-5" />
            </button>
            <h2 className="text-2xl font-bold text-white mb-4 flex items-center gap-2">
                {uploadMode === 'file' ? <UploadCloud className="text-indigo-400" /> : <Globe className="text-indigo-400" />}
                Add Learning Material
            </h2>
            <div className="flex gap-2 mb-5 p-1 bg-slate-950 rounded-xl border border-slate-800">
                <button
                    type="button"
                    onClick={() => setUploadMode('file')}
                    className={`flex-1 flex items-center justify-center gap-2 py-2 rounded-lg text-sm font-semibold transition-all ${uploadMode === 'file' ? 'bg-indigo-600 text-white shadow' : 'text-slate-400 hover:text-white'}`}
                >
                    <UploadCloud className="w-4 h-4" /> Upload File
                </button>
                <button
                    type="button"
                    onClick={() => setUploadMode('url')}
                    className={`flex-1 flex items-center justify-center gap-2 py-2 rounded-lg text-sm font-semibold transition-all ${uploadMode === 'url' ? 'bg-indigo-600 text-white shadow' : 'text-slate-400 hover:text-white'}`}
                >
                    <Globe className="w-4 h-4" /> Website URL
                </button>
            </div>
            <form onSubmit={handleUploadSubmit} className="space-y-4">
                {uploadMode === 'file' ? (
                <div>
                    <label className="block text-sm font-medium text-slate-400 mb-1">File (PDF, TXT, MD, DOCX, PPTX)</label>
                    <input 
                        type="file" 
                        ref={fileInputRef} 
                        accept=".pdf,.txt,.md,.docx,.pptx,application/pdf,text/plain,text/markdown,application/vnd.openxmlformats-officedocument.wordprocessingml.document,application/vnd.openxmlformats-officedocument.presentationml.presentation"
                        required
                        className="w-full bg-slate-950 border border-slate-800 rounded-xl px-4 py-3 text-slate-200 file:mr-4 file:py-2 file:px-4 file:rounded-full file:border-0 file:text-sm file:font-semibold file:bg-indigo-500/20 file:text-indigo-400 hover:file:bg-indigo-500/30 transition-colors"
                    />
                </div>
                ) : (
                <div>
                    <label className="block text-sm font-medium text-slate-400 mb-1">Website URL</label>
                    <input 
                        type="url" 
                        value={uploadForm.url}
                        onChange={(e) => setUploadForm({...uploadForm, url: e.target.value})}
                        placeholder="https://example.com/article"
                        required
                        className="w-full bg-slate-950 border border-slate-800 rounded-xl px-4 py-2.5 text-slate-200 focus:outline-none focus:border-indigo-500"
                    />
                </div>
                )}
                <div>
                    <label className="block text-sm font-medium text-slate-400 mb-1">Title (Optional)</label>
                    <input 
                        type="text" 
                        value={uploadForm.title}
                        onChange={(e) => setUploadForm({...uploadForm, title: e.target.value})}
                        placeholder="Leave blank to use filename"
                        className="w-full bg-slate-950 border border-slate-800 rounded-xl px-4 py-2 text-slate-200 focus:outline-none focus:border-indigo-500"
                    />
                </div>
                <div>
                    <label className="block text-sm font-medium text-slate-400 mb-1">Description</label>
                    <textarea 
                        value={uploadForm.description}
                        onChange={(e) => setUploadForm({...uploadForm, description: e.target.value})}
                        className="w-full bg-slate-950 border border-slate-800 rounded-xl px-4 py-2 text-slate-200 focus:outline-none focus:border-indigo-500 h-24"
                    />
                </div>
                <div>
                    <label className="block text-sm font-medium text-slate-400 mb-1">Topic Folder</label>
                    <select 
                        value={uploadForm.topic}
                        onChange={(e) => setUploadForm({...uploadForm, topic: e.target.value})}
                        className="w-full bg-slate-950 border border-slate-800 rounded-xl px-4 py-2 text-slate-200 focus:outline-none focus:border-indigo-500"
                    >
                        <option value="AUTO">Auto-Detect from Content</option>
                        <option value="Databases">Databases</option>
                        <option value="Operating Systems">Operating Systems</option>
                        <option value="Computer Networks">Computer Networks</option>
                        <option value="Data Structures">Data Structures</option>
                        <option value="Algorithms">Algorithms</option>
                        <option value="Cybersecurity">Cybersecurity</option>
                        <option value="General">General</option>
                    </select>
                </div>
                <div>
                    <label className="block text-sm font-medium text-slate-400 mb-1">Difficulty</label>
                    <select 
                        value={uploadForm.difficulty}
                        onChange={(e) => setUploadForm({...uploadForm, difficulty: e.target.value})}
                        className="w-full bg-slate-950 border border-slate-800 rounded-xl px-4 py-2 text-slate-200 focus:outline-none focus:border-indigo-500"
                    >
                        <option value="Beginner">Beginner</option>
                        <option value="Intermediate">Intermediate</option>
                        <option value="Advanced">Advanced</option>
                        <option value="Expert">Expert</option>
                    </select>
                </div>
                <div className="pt-4 flex justify-end gap-3">
                    <button type="button" onClick={() => setShowUploadModal(false)} className="px-5 py-2.5 rounded-xl font-medium text-slate-400 hover:text-white hover:bg-slate-800 transition-colors">
                        Cancel
                    </button>
                    <button type="submit" disabled={uploading} className="flex items-center gap-2 bg-indigo-600 hover:bg-indigo-500 disabled:bg-indigo-600/50 text-white px-5 py-2.5 rounded-xl font-semibold shadow-lg shadow-indigo-500/25 transition-colors">
                        {uploading ? <div className="animate-spin rounded-full h-4 w-4 border-b-2 border-white"></div> : <UploadCloud className="w-4 h-4" />}
                        {uploading ? 'Processing...' : 'Upload & Process'}
                    </button>
                </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
}
